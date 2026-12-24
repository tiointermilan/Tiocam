package com.example.camera.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.view.Display
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.atan2

class HorizonAndBatteryMonitor(private val context: Context) {

    private val _horizonDegrees = MutableStateFlow(0f)
    val horizonDegrees: StateFlow<Float> = _horizonDegrees.asStateFlow()

    private val _batteryPercent = MutableStateFlow(100)
    val batteryPercent: StateFlow<Int> = _batteryPercent.asStateFlow()

    private val _batteryTempC = MutableStateFlow(33.0f)
    val batteryTempC: StateFlow<Float> = _batteryTempC.asStateFlow()

    private val _isThermalGuardActive = MutableStateFlow(false)
    val isThermalGuardActive: StateFlow<Boolean> = _isThermalGuardActive.asStateFlow()

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var smoothedAngle = 0f
    private var sensorRegistered = false
    private var batteryRegistered = false
    private var thermalRegistered = false
    private var osThermalHot = false

    private val thermalListener: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        PowerManager.OnThermalStatusChangedListener { status ->
            osThermalHot = status >= PowerManager.THERMAL_STATUS_MODERATE
            updateThermalGuard()
        }
    } else {
        null
    }

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val rawX = event.values[0]
            val rawY = event.values[1]
            val rotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0

            val (ax, ay) = when (rotation) {
                Surface.ROTATION_90 -> -rawY to rawX
                Surface.ROTATION_180 -> -rawX to -rawY
                Surface.ROTATION_270 -> rawY to -rawX
                else -> rawX to rawY
            }

            if (abs(ax) + abs(ay) > 3.5f) {
                val angle = Math.toDegrees(atan2(ax.toDouble(), ay.toDouble())).toFloat()
                    .coerceIn(-45f, 45f)
                smoothedAngle = smoothedAngle * 0.82f + angle * 0.18f
                _horizonDegrees.value = if (abs(smoothedAngle) < 0.8f) 0f else smoothedAngle
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent == null) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0 && scale > 0) {
                _batteryPercent.value = ((level * 100f) / scale).toInt().coerceIn(0, 100)
            }
            val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
            if (tempTenths > 0) {
                _batteryTempC.value = tempTenths / 10f
                updateThermalGuard()
            }
        }
    }

    private fun updateThermalGuard() {
        _isThermalGuardActive.value = osThermalHot || _batteryTempC.value >= 41.0f
    }

    fun start() {
        if (!sensorRegistered && accelerometer != null) {
            sensorManager?.registerListener(
                sensorListener,
                accelerometer,
                SensorManager.SENSOR_DELAY_UI
            )
            sensorRegistered = true
        }
        if (!batteryRegistered) {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val sticky = context.registerReceiver(batteryReceiver, filter)
            sticky?.let { batteryReceiver.onReceive(context, it) }
            batteryRegistered = true
        }
        if (!thermalRegistered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val listener = thermalListener as? PowerManager.OnThermalStatusChangedListener
            if (listener != null && powerManager != null) {
                try {
                    powerManager.addThermalStatusListener(listener)
                    osThermalHot = powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
                    updateThermalGuard()
                    thermalRegistered = true
                } catch (_: Exception) {
                }
            }
        }
    }

    fun stop() {
        if (sensorRegistered) {
            sensorManager?.unregisterListener(sensorListener)
            sensorRegistered = false
        }
        if (batteryRegistered) {
            try {
                context.unregisterReceiver(batteryReceiver)
            } catch (_: IllegalArgumentException) {
            }
            batteryRegistered = false
        }
        if (thermalRegistered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val listener = thermalListener as? PowerManager.OnThermalStatusChangedListener
            if (listener != null && powerManager != null) {
                try {
                    powerManager.removeThermalStatusListener(listener)
                } catch (_: Exception) {
                }
            }
            thermalRegistered = false
        }
    }
}
