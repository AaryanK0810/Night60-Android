package com.personal.night60.model

enum class CaptureMode(val label: String, val subtitle: String) {
    NIGHT("Night", "Stacks frames to brighten dark scenes & reduce noise"),
    TRAILS("Light Trails", "Captures light streaks, stars, and moving lights")
}

enum class SelfTimerOption(val seconds: Int, val label: String) {
    OFF(0, "Off"),
    THREE(3, "3s"),
    FIVE(5, "5s");

    fun next(): SelfTimerOption {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

data class CameraLensOption(
    val cameraId: String,
    val label: String,
    val focalLength: Float
)

data class CaptureSettings(
    val durationSeconds: Int = 30,
    val mode: CaptureMode = CaptureMode.NIGHT,
    val selfTimer: SelfTimerOption = SelfTimerOption.THREE,
    val brightnessBoostEV: Float = 1.0f,
    val autoISO: Boolean = true,
    val manualISO: Int = 800
) {
    companion object {
        const val MIN_DURATION = 1
        const val MAX_DURATION = 60
        val QUICK_PRESETS = listOf(10, 30, 45, 60)
    }
}

sealed class CaptureState {
    data object Idle : CaptureState()
    data class Countdown(val remaining: Int) : CaptureState()
    data class Capturing(
        val elapsedSeconds: Double,
        val totalSeconds: Double,
        val frames: Int
    ) : CaptureState()
    data object Processing : CaptureState()
}
