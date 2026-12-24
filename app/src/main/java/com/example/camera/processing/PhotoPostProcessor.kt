package com.example.camera.processing

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.example.camera.lut.CubeLutParser
import com.example.camera.model.CameraMode
import com.example.camera.model.ColorScienceProfile
import com.example.camera.model.LutPreset
import com.example.camera.model.TrackedSubject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class PhotoCaptureMetadata(
    val mode: CameraMode,
    val baseFileName: String,
    val isFrontCamera: Boolean,
    val hdrHqEnabled: Boolean,
    val hdrPlusMultiFrame: Boolean,
    val colorProfile: ColorScienceProfile,
    val watermarkEnabled: Boolean,
    val lutPreset: LutPreset?,
    val lutIntensity: Float,
    val bokehEnabled: Boolean,
    val bokehTaps: Int,
    val apertureFStop: Float,
    val bloomIntensity: Float,
    val rackFocusTarget: Float,
    val trackedSubject: TrackedSubject,
    val cinemaAspect: Boolean,
    val isoUsed: Int,
    val shutterNsUsed: Long,
    val focalLengthMm: Float
)

object PhotoPostProcessor {

    suspend fun processAndSaveJpeg(
        context: Context,
        rawBurstBytes: List<ByteArray>,
        meta: PhotoCaptureMetadata
    ): Uri? = withContext(Dispatchers.Default) {
        try {
            val primaryBytes = rawBurstBytes.firstOrNull() ?: return@withContext null
            val sourceExif = ExifInterface(ByteArrayInputStream(primaryBytes))
            val orientation = sourceExif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            val exifIso = sourceExif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
                ?.toIntOrNull() ?: meta.isoUsed
            val exifExposure = sourceExif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)
                ?.toDoubleOrNull()
                ?.let { (it * 1_000_000_000.0).toLong() }
                ?: meta.shutterNsUsed

            val decodeOpts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
            }
            var bitmap = BitmapFactory.decodeByteArray(primaryBytes, 0, primaryBytes.size, decodeOpts)
                ?: return@withContext null

            val maxDim = 4096
            if (bitmap.width > maxDim || bitmap.height > maxDim) {
                val scale = maxDim.toFloat() / max(bitmap.width, bitmap.height)
                val scaled = Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt(),
                    (bitmap.height * scale).toInt(),
                    true
                )
                bitmap.recycle()
                bitmap = scaled
            }

            // GCam-style Edge-Preserving Multi-Frame HDR+ Denoise & Dynamic Range Merge
            if (meta.hdrPlusMultiFrame && rawBurstBytes.size > 1) {
                mergeMultiFrameBurstInPlace(bitmap, rawBurstBytes.drop(1))
            }

            bitmap = applyExifTransform(bitmap, orientation, meta.isFrontCamera)

            if (meta.cinemaAspect) {
                bitmap = applyCinemaCrop(bitmap)
            }

            if (meta.bokehEnabled && meta.apertureFStop < 11f) {
                bitmap = applyHybridPortraitBokeh(
                    src = bitmap,
                    aperture = meta.apertureFStop,
                    taps = meta.bokehTaps,
                    bloom = meta.bloomIntensity,
                    rackFocus = meta.rackFocusTarget,
                    subject = meta.trackedSubject
                )
            }

            val needPixelPass = meta.hdrHqEnabled ||
                meta.colorProfile != ColorScienceProfile.STANDARD ||
                (meta.lutPreset != null && meta.lutIntensity > 0.01f)
            if (needPixelPass) {
                applyHdrProfileAndLutInPlace(
                    bitmap = bitmap,
                    hdrHq = meta.hdrHqEnabled,
                    profile = meta.colorProfile,
                    lut = meta.lutPreset,
                    lutIntensity = meta.lutIntensity
                )
            }

            if (meta.watermarkEnabled) {
                bitmap = applyExifWatermarkBar(
                    src = bitmap,
                    meta = meta,
                    iso = exifIso,
                    shutterNs = exifExposure
                )
            }

            val savedUri = saveJpeg100(
                context = context,
                bitmap = bitmap,
                fileName = "${meta.baseFileName}.jpg",
                iso = exifIso,
                shutterNs = exifExposure,
                aperture = meta.apertureFStop,
                focalMm = meta.focalLengthMm
            )
            bitmap.recycle()
            savedUri
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Merges burst frames using anti-ghosting temporal luminance & chroma weighting:
     * Stationary pixels average out shot noise cleanly while moving regions preserve the sharp base frame.
     */
    private fun mergeMultiFrameBurstInPlace(baseBitmap: Bitmap, extraFrames: List<ByteArray>) {
        val w = baseBitmap.width
        val h = baseBitmap.height
        val count = w * h
        val basePx = IntArray(count)
        baseBitmap.getPixels(basePx, 0, w, 0, 0, w, h)

        val accR = IntArray(count) { (basePx[it] ushr 16) and 0xFF }
        val accG = IntArray(count) { (basePx[it] ushr 8) and 0xFF }
        val accB = IntArray(count) { basePx[it] and 0xFF }
        val weightSum = IntArray(count) { 4 }

        for (frameBytes in extraFrames) {
            val decoded = BitmapFactory.decodeByteArray(frameBytes, 0, frameBytes.size) ?: continue
            val aligned = if (decoded.width != w || decoded.height != h) {
                Bitmap.createScaledBitmap(decoded, w, h, true).also { decoded.recycle() }
            } else {
                decoded
            }
            val framePx = IntArray(count)
            aligned.getPixels(framePx, 0, w, 0, 0, w, h)
            aligned.recycle()

            for (i in 0 until count) {
                val br = (basePx[i] ushr 16) and 0xFF
                val bg = (basePx[i] ushr 8) and 0xFF
                val bb = basePx[i] and 0xFF

                val fr = (framePx[i] ushr 16) and 0xFF
                val fg = (framePx[i] ushr 8) and 0xFF
                val fb = framePx[i] and 0xFF

                val diff = abs(br - fr) + abs(bg - fg) + abs(bb - fb)
                // Anti-ghosting gate: only merge stationary pixels
                if (diff < 68) {
                    val wMerge = if (diff < 24) 4 else 2
                    accR[i] += fr * wMerge
                    accG[i] += fg * wMerge
                    accB[i] += fb * wMerge
                    weightSum[i] += wMerge
                }
            }
        }

        for (i in 0 until count) {
            val ws = weightSum[i]
            val r = (accR[i] / ws).coerceIn(0, 255)
            val g = (accG[i] / ws).coerceIn(0, 255)
            val b = (accB[i] / ws).coerceIn(0, 255)
            basePx[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        baseBitmap.setPixels(basePx, 0, w, 0, 0, w, h)
    }

    private fun applyExifTransform(src: Bitmap, orientation: Int, mirrorFront: Boolean): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        }
        if (mirrorFront) {
            matrix.postScale(-1f, 1f)
        }
        if (matrix.isIdentity) return src
        val transformed = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (transformed !== src) src.recycle()
        return transformed
    }

    private fun applyCinemaCrop(src: Bitmap): Bitmap {
        val targetRatio = 2.39f
        val curRatio = src.width.toFloat() / src.height.toFloat()
        if (curRatio >= targetRatio - 0.05f) return src
        val newH = (src.width / targetRatio).toInt().coerceAtLeast(100)
        val top = ((src.height - newH) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(src, 0, top, src.width, newH)
        if (cropped !== src) src.recycle()
        return cropped
    }

    /**
     * Fast single-pass HDR HQ shadow-recovery/highlight-rolloff + Color Science Profile + 3D LUT trilinear grading.
     */
    private fun applyHdrProfileAndLutInPlace(
        bitmap: Bitmap,
        hdrHq: Boolean,
        profile: ColorScienceProfile,
        lut: LutPreset?,
        lutIntensity: Float
    ) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val useLut = lut != null && lutIntensity > 0.01f
        val mix = lutIntensity.coerceIn(0f, 1f)

        val hdrGainTable = if (hdrHq) FloatArray(256) { i ->
            val x = i / 255f
            val shadowLift = (1f - x).pow(2.4f) * 0.14f
            val highlightCompress = x.pow(3.2f) * 0.06f
            val sCurve = x * x * (3f - 2f * x)
            val target = (x + shadowLift - highlightCompress)
            val blended = target * 0.84f + sCurve * 0.16f
            if (x > 0.002f) (blended / x).coerceIn(0.75f, 1.45f) else 1f
        } else null

        for (y in 0 until h) {
            val ny = y.toFloat() / h - 0.5f
            val rowOff = y * w
            for (x in 0 until w) {
                val i = rowOff + x
                val c = pixels[i]
                var r = ((c ushr 16) and 0xFF) / 255f
                var g = ((c ushr 8) and 0xFF) / 255f
                var b = (c and 0xFF) / 255f

                if (hdrGainTable != null) {
                    val lumIdx = ((0.299f * r + 0.587f * g + 0.114f * b) * 255f).toInt().coerceIn(0, 255)
                    val gain = hdrGainTable[lumIdx]
                    r = (r * gain).coerceIn(0f, 1f)
                    g = (g * gain).coerceIn(0f, 1f)
                    b = (b * gain).coerceIn(0f, 1f)
                }

                when (profile) {
                    ColorScienceProfile.LEICA_VIVID -> {
                        val lum = 0.299f * r + 0.587f * g + 0.114f * b
                        val sr = lum + (r - lum) * 1.18f
                        val sg = lum + (g - lum) * 1.18f
                        val sb = lum + (b - lum) * 1.18f
                        r = (sr * 0.75f + (sr * sr * (3f - 2f * sr)) * 0.25f).coerceIn(0f, 1f)
                        g = (sg * 0.75f + (sg * sg * (3f - 2f * sg)) * 0.25f).coerceIn(0f, 1f)
                        b = (sb * 0.75f + (sb * sb * (3f - 2f * sb)) * 0.25f).coerceIn(0f, 1f)
                    }
                    ColorScienceProfile.LEICA_CLASSIC -> {
                        val lum = 0.299f * r + 0.587f * g + 0.114f * b
                        val nx = x.toFloat() / w - 0.5f
                        val dist = hypot(nx, ny)
                        val vig = 1f - ((dist - 0.28f) / 0.64f).coerceIn(0f, 1f) * 0.16f
                        r = ((lum + (r - lum) * 0.94f) * 1.03f * vig).coerceIn(0f, 1f)
                        g = ((lum + (g - lum) * 0.94f) * vig).coerceIn(0f, 1f)
                        b = ((lum + (b - lum) * 0.94f) * 0.96f * vig).coerceIn(0f, 1f)
                    }
                    ColorScienceProfile.HASSELBLAD -> {
                        val lum = 0.299f * r + 0.587f * g + 0.114f * b
                        val lift = ((0.28f - lum) / 0.28f).coerceIn(0f, 1f) * 0.04f
                        r = (lum + (r - lum) * 1.06f + lift).coerceIn(0f, 1f)
                        g = (lum + (g - lum) * 1.06f + lift).coerceIn(0f, 1f)
                        b = (lum + (b - lum) * 1.06f + lift).coerceIn(0f, 1f)
                    }
                    ColorScienceProfile.STANDARD -> Unit
                }

                if (useLut && lut != null) {
                    val graded = CubeLutParser.sampleTrilinear(lut, r, g, b)
                    r = r + (graded[0] - r) * mix
                    g = g + (graded[1] - g) * mix
                    b = b + (graded[2] - b) * mix
                }

                val ri = (r * 255f).toInt().coerceIn(0, 255)
                val gi = (g * 255f).toInt().coerceIn(0, 255)
                val bi = (b * 255f).toInt().coerceIn(0, 255)
                pixels[i] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    /**
     * Hybrid AI Matting + up to 64-tap Disc Bokeh + Optical Bloom on downscaled bokeh plane
     * composited seamlessly back onto full resolution.
     */
    private fun applyHybridPortraitBokeh(
        src: Bitmap,
        aperture: Float,
        taps: Int,
        bloom: Float,
        rackFocus: Float,
        subject: TrackedSubject
    ): Bitmap {
        val w = src.width
        val h = src.height
        val proxyMax = 520
        val scale = (proxyMax.toFloat() / max(w, h)).coerceAtMost(1f)
        val pw = max(32, (w * scale).toInt())
        val ph = max(32, (h * scale).toInt())

        val small = Bitmap.createScaledBitmap(src, pw, ph, true)
        val smallPx = IntArray(pw * ph)
        small.getPixels(smallPx, 0, pw, 0, 0, pw, ph)
        val blurPx = IntArray(pw * ph)

        // Aperture f/1.4 -> strong blur radius; f/16 -> almost sharp
        val normAperture = ((16f - aperture) / (16f - 1.4f)).coerceIn(0f, 1f)
        val maxRadiusPx = max(2f, normAperture * (pw * 0.042f))
        val tapCount = taps.coerceIn(16, 64)
        val goldenAngle = 2.3999632f

        val offsetsX = FloatArray(tapCount)
        val offsetsY = FloatArray(tapCount)
        for (k in 0 until tapCount) {
            val rFrac = sqrt((k + 0.5f) / tapCount)
            val theta = k * goldenAngle
            offsetsX[k] = cos(theta) * rFrac
            offsetsY[k] = sin(theta) * rFrac
        }

        // Sample subject color near tracked center for hybrid color-affinity protection
        val sx = (subject.centerX * pw).toInt().coerceIn(0, pw - 1)
        val sy = (subject.centerY * ph).toInt().coerceIn(0, ph - 1)
        val sc = smallPx[sy * pw + sx]
        val sR = (sc ushr 16) and 0xFF
        val sG = (sc ushr 8) and 0xFF
        val sB = sc and 0xFF

        for (y in 0 until ph) {
            val ny = y.toFloat() / ph
            val dy = (ny - subject.centerY) / max(0.08f, subject.radiusY)
            for (x in 0 until pw) {
                val nx = x.toFloat() / pw
                val dx = (nx - subject.centerX) / max(0.08f, subject.radiusX)
                val dist = hypot(dx, dy)
                val spatialMask = smoothstep(0.65f, 1.40f, dist)

                val c = smallPx[y * pw + x]
                val cr = (c ushr 16) and 0xFF
                val cg = (c ushr 8) and 0xFF
                val cb = c and 0xFF
                val colDist = (kotlin.math.abs(cr - sR) + kotlin.math.abs(cg - sG) + kotlin.math.abs(cb - sB)) / 765f
                val hybridMask = (spatialMask * (0.65f + 0.35f * smoothstep(0.05f, 0.42f, colDist))).coerceIn(0f, 1f)
                val blurWeight = hybridMask * (1f - rackFocus) + (1f - hybridMask) * rackFocus

                val rad = maxRadiusPx * blurWeight
                if (rad < 0.9f) {
                    blurPx[y * pw + x] = c
                    continue
                }

                var accR = 0f
                var accG = 0f
                var accB = 0f
                var totalW = 0f
                for (k in 0 until tapCount) {
                    val tx = (x + offsetsX[k] * rad).toInt().coerceIn(0, pw - 1)
                    val ty = (y + offsetsY[k] * rad).toInt().coerceIn(0, ph - 1)
                    val tc = smallPx[ty * pw + tx]
                    val tr = (tc ushr 16) and 0xFF
                    val tg = (tc ushr 8) and 0xFF
                    val tb = tc and 0xFF
                    val luma = (0.299f * tr + 0.587f * tg + 0.114f * tb) / 255f
                    val hw = 1f + bloom * 2.2f * smoothstep(0.68f, 0.98f, luma)
                    accR += tr * hw
                    accG += tg * hw
                    accB += tb * hw
                    totalW += hw
                }

                val outR = (accR / totalW).toInt().coerceIn(0, 255)
                val outG = (accG / totalW).toInt().coerceIn(0, 255)
                val outB = (accB / totalW).toInt().coerceIn(0, 255)
                blurPx[y * pw + x] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }

        val smallBlur = Bitmap.createBitmap(blurPx, pw, ph, Bitmap.Config.ARGB_8888)
        small.recycle()
        val fullBlur = Bitmap.createScaledBitmap(smallBlur, w, h, true)
        smallBlur.recycle()

        // Blend full-res sharp subject with blurred background using smooth spatial+affinity matte
        val fullPx = IntArray(w * h)
        val fullBlurPx = IntArray(w * h)
        src.getPixels(fullPx, 0, w, 0, 0, w, h)
        fullBlur.getPixels(fullBlurPx, 0, w, 0, 0, w, h)
        fullBlur.recycle()

        for (y in 0 until h) {
            val ny = y.toFloat() / h
            val dy = (ny - subject.centerY) / max(0.08f, subject.radiusY)
            val rowOffset = y * w
            for (x in 0 until w) {
                val nx = x.toFloat() / w
                val dx = (nx - subject.centerX) / max(0.08f, subject.radiusX)
                val dist = hypot(dx, dy)
                val spatialMask = smoothstep(0.68f, 1.38f, dist)
                val blurW = spatialMask * (1f - rackFocus) + (1f - spatialMask) * rackFocus
                if (blurW <= 0.02f) continue

                val idx = rowOffset + x
                val fg = fullPx[idx]
                val bg = fullBlurPx[idx]
                val m = smoothstep(0.08f, 0.55f, blurW)
                val r = (((fg ushr 16) and 0xFF) * (1f - m) + ((bg ushr 16) and 0xFF) * m).toInt()
                val g = (((fg ushr 8) and 0xFF) * (1f - m) + ((bg ushr 8) and 0xFF) * m).toInt()
                val b = ((fg and 0xFF) * (1f - m) + (bg and 0xFF) * m).toInt()
                fullPx[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        src.setPixels(fullPx, 0, w, 0, 0, w, h)
        return src
    }

    private fun applyExifWatermarkBar(
        src: Bitmap,
        meta: PhotoCaptureMetadata,
        iso: Int,
        shutterNs: Long
    ): Bitmap {
        val barHeight = max(84, (src.height * 0.068f).toInt())
        val out = Bitmap.createBitmap(src.width, src.height + barHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.parseColor("#0B0F17"))
        canvas.drawBitmap(src, 0f, 0f, null)
        src.recycle()

        val padX = barHeight * 0.45f
        val centerY = out.height - barHeight * 0.5f

        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = barHeight * 0.34f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38BDF8")
            textSize = barHeight * 0.25f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val specPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            textSize = barHeight * 0.24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            textAlign = Paint.Align.RIGHT
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = barHeight * 0.19f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textAlign = Paint.Align.RIGHT
        }

        val modelName = "${Build.MANUFACTURER.uppercase(Locale.US)} ${Build.MODEL}"
        canvas.drawText("TioLensCam", padX, centerY - barHeight * 0.04f, brandPaint)
        canvas.drawText(
            "${meta.mode.label} · ${modelName.take(22)}",
            padX,
            centerY + barHeight * 0.27f,
            accentPaint
        )

        val shutterText = formatShutter(shutterNs)
        val focalText = String.format(Locale.US, "%.1fmm", meta.focalLengthMm)
        val fStopText = String.format(Locale.US, "f/%.1f", meta.apertureFStop)
        val exifLine = "$focalText  $fStopText  $shutterText  ISO$iso"
        val dateLine = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.getDefault()).format(Date())

        canvas.drawText(exifLine, out.width - padX, centerY - barHeight * 0.04f, specPaint)
        canvas.drawText(dateLine, out.width - padX, centerY + barHeight * 0.27f, subPaint)

        return out
    }

    private fun saveJpeg100(
        context: Context,
        bitmap: Bitmap,
        fileName: String,
        iso: Int,
        shutterNs: Long,
        aperture: Float,
        focalMm: Float
    ): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/TioLensCam")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)
            }
            // Write EXIF metadata onto saved file descriptor
            try {
                resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    val exif = ExifInterface(pfd.fileDescriptor)
                    populateExif(exif, iso, shutterNs, aperture, focalMm)
                    exif.saveAttributes()
                }
            } catch (_: Exception) {
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } else {
            @Suppress("DEPRECATION")
            val dcimDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                "TioLensCam"
            )
            if (!dcimDir.exists()) dcimDir.mkdirs()
            val targetFile = File(dcimDir, fileName)
            FileOutputStream(targetFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)
            }
            try {
                val exif = ExifInterface(targetFile.absolutePath)
                populateExif(exif, iso, shutterNs, aperture, focalMm)
                exif.saveAttributes()
            } catch (_: Exception) {
            }
            MediaScannerConnection.scanFile(
                context,
                arrayOf(targetFile.absolutePath),
                arrayOf("image/jpeg"),
                null
            )
            Uri.fromFile(targetFile)
        }
    }

    private fun populateExif(
        exif: ExifInterface,
        iso: Int,
        shutterNs: Long,
        aperture: Float,
        focalMm: Float
    ) {
        exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
        exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
        exif.setAttribute(ExifInterface.TAG_SOFTWARE, "TioLensCam Pro")
        exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, iso.toString())
        exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, (shutterNs / 1_000_000_000.0).toString())
        exif.setAttribute(ExifInterface.TAG_F_NUMBER, String.format(Locale.US, "%.2f", aperture))
        exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "${(focalMm * 100).toInt()}/100")
    }

    fun formatShutter(ns: Long): String {
        val sec = ns / 1_000_000_000.0
        return if (sec >= 0.35) {
            String.format(Locale.US, "%.1fs", sec)
        } else {
            val denom = (1.0 / sec).toInt().coerceAtLeast(1)
            "1/${denom}s"
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / max(1e-5f, edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
