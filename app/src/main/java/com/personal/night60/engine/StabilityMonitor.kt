package com.personal.night60.engine

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.sqrt

/**
 * Monitors gyroscope and linear acceleration to detect when the Android phone is
 * steady (e.g., on a tripod or resting surface) for long night exposures.
 */
class StabilityMonitor(context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val accelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)

    private val _isSteady = MutableStateFlow(false)
    val isSteady: StateFlow<Boolean> = _isSteady.asStateFlow()

    private var lastGyroMag: Float = 0f
    private var lastAccelMag: Float = 0f
    private var steadyCount: Int = 0
    private val requiredSamples = 8
    private var lastEvalMs: Long = 0L

    fun start() {
        gyroSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        accelSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        steadyCount = 0
        _isSteady.value = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val mag = sqrt(x * x + y * y + z * z)

        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> lastGyroMag = mag
            Sensor.TYPE_LINEAR_ACCELERATION -> lastAccelMag = mag
        }

        val now = System.currentTimeMillis()
        if (now - lastEvalMs < 100L) return
        lastEvalMs = now

        val gyroStill = (gyroSensor == null) || (lastGyroMag < 0.04f)
        val accelStill = (accelSensor == null) || (lastAccelMag < 0.18f)

        if (gyroStill && accelStill) {
            steadyCount = (steadyCount + 1).coerceAtMost(requiredSamples)
        } else {
            steadyCount = 0
        }

        val steady = steadyCount >= requiredSamples
        if (_isSteady.value != steady) {
            _isSteady.value = steady
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
