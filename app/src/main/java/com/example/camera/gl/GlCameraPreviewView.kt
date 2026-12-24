package com.example.camera.gl

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat

@Composable
fun GlCameraPreviewView(
    renderParams: GlRenderParams,
    onSurfaceProviderReady: (Preview.SurfaceProvider) -> Unit,
    modifier: Modifier = Modifier
) {
    val renderer = remember { CameraGlRenderer() }

    LaunchedEffect(renderParams) {
        renderer.updateRenderParams(renderParams)
    }

    DisposableEffect(Unit) {
        onDispose {
            renderer.stop()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val mainExecutor = ContextCompat.getMainExecutor(ctx)
            TextureView(ctx).apply {
                isOpaque = true
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(
                        surfaceTexture: SurfaceTexture,
                        width: Int,
                        height: Int
                    ) {
                        renderer.start(surfaceTexture, width, height) {
                            val provider = Preview.SurfaceProvider { request: SurfaceRequest ->
                                request.setTransformationInfoListener(mainExecutor) { info ->
                                    renderer.updateTransformation(info.rotationDegrees)
                                }
                                renderer.attachCameraResolution(
                                    resolution = request.resolution,
                                    rotationDegrees = 90
                                ) { inputSurface ->
                                    request.provideSurface(inputSurface, mainExecutor) { result ->
                                        // CameraX signals when it's done with the surface
                                        if (result.resultCode != SurfaceRequest.Result.RESULT_SURFACE_USED_SUCCESSFULLY) {
                                            inputSurface.release()
                                        }
                                    }
                                }
                            }
                            mainExecutor.execute {
                                onSurfaceProviderReady(provider)
                            }
                        }
                    }

                    override fun onSurfaceTextureSizeChanged(
                        surfaceTexture: SurfaceTexture,
                        width: Int,
                        height: Int
                    ) {
                        renderer.updateOutputSize(width, height)
                    }

                    override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                        renderer.stop()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
                }
            }
        }
    )
}
