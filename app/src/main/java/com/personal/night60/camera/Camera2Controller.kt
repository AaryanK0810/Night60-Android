package com.personal.night60.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Range
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.TextureView
import com.personal.night60.engine.ExposureStacker
import com.personal.night60.model.CameraLensOption
import com.personal.night60.model.CaptureSettings
import com.personal.night60.model.CaptureState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import kotlin.math.abs

/**
 * Controls Android Camera2 long-exposure capture, manual shutter/ISO locking,
 * multi-frame linear-light stacking, and Gallery saving.
 */
class Camera2Controller(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val stacker = ExposureStacker()

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    private var textureView: TextureView? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null

    private var previewSize: Size = Size(1920, 1080)
    private var captureSize: Size = Size(1920, 1080)
    private var sensorOrientation: Int = 90
    private var activeArraySize: Rect? = null
    private var supportsManualSensor: Boolean = false
    private var exposureTimeRange: Range<Long>? = null
    private var isoRange: Range<Int>? = null
    private var aeCompRange: Range<Int>? = null

    // Tracked from live preview CaptureResults before capture starts
    @Volatile private var lastPreviewExposureNs: Long = 33_333_333L
    @Volatile private var lastPreviewISO: Int = 400
    @Volatile private var lastFocusDistance: Float? = null
    @Volatile private var deviceRotationDegrees: Int = 0

    // Active capture state (touched on cameraHandler)
    @Volatile private var isAccumulating: Boolean = false
    private var skippedInitialFrames: Int = 0
    private var activeSettings: CaptureSettings = CaptureSettings()
    private var activeRotationDegrees: Int = 90
    private var lastPreviewEmitMs: Long = 0L

    private var countdownRunnable: Runnable? = null
    private var progressRunnable: Runnable? = null
    private var captureStartMs: Long = 0L

    // MARK: - Observable State
    private val _availableLenses = MutableStateFlow<List<CameraLensOption>>(emptyList())
    val availableLenses: StateFlow<List<CameraLensOption>> = _availableLenses.asStateFlow()

    private val _selectedLens = MutableStateFlow<CameraLensOption?>(null)
    val selectedLens: StateFlow<CameraLensOption?> = _selectedLens.asStateFlow()

    private val _settings = MutableStateFlow(CaptureSettings())
    val settings: StateFlow<CaptureSettings> = _settings.asStateFlow()

    private val _captureState = MutableStateFlow<CaptureState>(CaptureState.Idle)
    val captureState: StateFlow<CaptureState> = _captureState.asStateFlow()

    private val _livePreviewBitmap = MutableStateFlow<Bitmap?>(null)
    val livePreviewBitmap: StateFlow<Bitmap?> = _livePreviewBitmap.asStateFlow()

    private val _lastCapturedBitmap = MutableStateFlow<Bitmap?>(null)
    val lastCapturedBitmap: StateFlow<Bitmap?> = _lastCapturedBitmap.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _sensorMinISO = MutableStateFlow(50)
    val sensorMinISO: StateFlow<Int> = _sensorMinISO.asStateFlow()

    private val _sensorMaxISO = MutableStateFlow(3200)
    val sensorMaxISO: StateFlow<Int> = _sensorMaxISO.asStateFlow()

    private val _perFrameDurationText = MutableStateFlow("1.0s")
    val perFrameDurationText: StateFlow<String> = _perFrameDurationText.asStateFlow()

    private val _manualSupported = MutableStateFlow(true)
    val manualSupported: StateFlow<Boolean> = _manualSupported.asStateFlow()

    private val orientationListener = object : OrientationEventListener(context) {
        override fun onOrientationChanged(orientation: Int) {
            if (orientation == ORIENTATION_UNKNOWN) return
            deviceRotationDegrees = when {
                orientation in 45..134 -> 90
                orientation in 135..224 -> 180
                orientation in 225..314 -> 270
                else -> 0
            }
        }
    }

    init {
        discoverBackLenses()
    }

    private fun discoverBackLenses() {
        val backCameras = mutableListOf<Pair<String, Float>>()
        runCatching {
            for (id in cameraManager.cameraIdList) {
                val chars = cameraManager.getCameraCharacteristics(id)
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                if (facing != CameraCharacteristics.LENS_FACING_BACK) continue
                val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
                if (map.getOutputSizes(ImageFormat.YUV_420_888).isNullOrEmpty()) continue

                val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                val focal = focals?.firstOrNull() ?: 4.0f
                backCameras.add(id to focal)
            }
        }

        if (backCameras.isEmpty()) return

        val main = backCameras.first()
        val options = mutableListOf<CameraLensOption>()

        // Look for an ultra-wide lens (noticeably shorter focal length than main wide)
        val ultraWide = backCameras
            .filter { it.first != main.first && it.second < main.second * 0.78f }
            .minByOrNull { it.second }

        if (ultraWide != null) {
            options.add(CameraLensOption(ultraWide.first, "0.5x", ultraWide.second))
        }
        options.add(CameraLensOption(main.first, "1x", main.second))

        _availableLenses.value = options
        _selectedLens.value = options.last() // default to 1x main wide
    }

    fun updateSettings(transform: (CaptureSettings) -> CaptureSettings) {
        _settings.value = transform(_settings.value)
    }

    fun attachTextureView(view: TextureView) {
        textureView = view
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                openCamera()
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                configurePreviewTransform(width, height)
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }

        if (view.isAvailable) {
            openCamera()
        }
    }

    fun start() {
        if (cameraThread == null) {
            cameraThread = HandlerThread("Night60Camera").apply { start() }
            cameraHandler = Handler(cameraThread!!.looper)
        }
        orientationListener.enable()
        if (textureView?.isAvailable == true && cameraDevice == null) {
            openCamera()
        }
    }

    fun stop() {
        cancelCapture()
        orientationListener.disable()
        closeCamera()
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    fun switchLens(lens: CameraLensOption) {
        if (_captureState.value != CaptureState.Idle) return
        if (_selectedLens.value?.cameraId == lens.cameraId) return
        _selectedLens.value = lens
        closeCamera()
        openCamera()
    }

    @SuppressLint("MissingPermission")
    fun openCamera() {
        val lens = _selectedLens.value ?: return
        val tv = textureView ?: return
        if (!tv.isAvailable) return

        if (cameraThread == null) {
            cameraThread = HandlerThread("Night60Camera").apply { start() }
            cameraHandler = Handler(cameraThread!!.looper)
        }

        runCatching {
            val chars = cameraManager.getCameraCharacteristics(lens.cameraId)
            inspectCharacteristics(chars)

            cameraManager.openCamera(lens.cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    createCaptureSession()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                    showBanner("Camera error ($error). Please reopen Night60.")
                }
            }, cameraHandler)
        }.onFailure { err ->
            showBanner("Could not open camera: ${err.localizedDescriptionOrMessage()}")
        }
    }

    private fun inspectCharacteristics(chars: CameraCharacteristics) {
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        activeArraySize = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)

        val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        exposureTimeRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        aeCompRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)

        supportsManualSensor = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) &&
            exposureTimeRange != null && isoRange != null
        _manualSupported.value = supportsManualSensor

        val minI = isoRange?.lower ?: 50
        val maxI = isoRange?.upper ?: 3200
        _sensorMinISO.value = minI
        _sensorMaxISO.value = maxI
        _settings.value = _settings.value.copy(
            manualISO = _settings.value.manualISO.coerceIn(minI, maxI)
        )

        val maxDurSec = if (supportsManualSensor && exposureTimeRange != null) {
            minOf(exposureTimeRange!!.upper / 1_000_000_000.0, 1.0)
        } else {
            0.3
        }
        _perFrameDurationText.value = String.format(Locale.US, "%.1fs", maxDurSec)

        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return

        // Choose crisp YUV capture resolution up to ~5 MP (fast stacking & safe memory on all phones)
        val yuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888) ?: emptyArray()
        captureSize = yuvSizes
            .filter { it.width <= 2600 && it.height <= 2000 && it.width * it.height <= 5_100_000 }
            .maxByOrNull { it.width * it.height }
            ?: yuvSizes.minByOrNull { abs(it.width * it.height - 2_073_600) }
            ?: Size(1920, 1080)

        // Pick preview size matching the capture aspect ratio (around 1080p for smooth 30fps viewfinder)
        val previewSizes = map.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
        val targetAspect = captureSize.width.toDouble() / captureSize.height.toDouble()
        previewSize = previewSizes
            .filter { it.width <= 1920 && it.height <= 1440 }
            .minByOrNull {
                val aspectDiff = abs((it.width.toDouble() / it.height.toDouble()) - targetAspect)
                aspectDiff * 10.0 + abs(it.width - 1440) / 1000.0
            }
            ?: Size(1280, 720)
    }

    private fun createCaptureSession() {
        val device = cameraDevice ?: return
        val tv = textureView ?: return
        val surfaceTexture = tv.surfaceTexture ?: return

        surfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
        mainHandler.post {
            configurePreviewTransform(tv.width, tv.height)
        }

        previewSurface?.release()
        previewSurface = Surface(surfaceTexture)

        imageReader?.close()
        imageReader = ImageReader.newInstance(
            captureSize.width,
            captureSize.height,
            ImageFormat.YUV_420_888,
            3
        ).apply {
            setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    processIncomingFrame(image)
                } finally {
                    image.close()
                }
            }, cameraHandler)
        }

        val outputs = listOf(previewSurface!!, imageReader!!.surface)
        runCatching {
            @Suppress("DEPRECATION")
            device.createCaptureSession(outputs, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    startAutoPreview()
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    showBanner("Failed to configure camera session.")
                }
            }, cameraHandler)
        }.onFailure { err ->
            showBanner("Session error: ${err.localizedDescriptionOrMessage()}")
        }
    }

    private fun startAutoPreview() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val surface = previewSurface ?: return

        runCatching {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
            }
            session.setRepeatingRequest(builder.build(), previewCaptureCallback, cameraHandler)
        }
    }

    private val previewCaptureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { lastPreviewExposureNs = it }
            result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { lastPreviewISO = it }
            result.get(CaptureResult.LENS_FOCUS_DISTANCE)?.let { lastFocusDistance = it }
        }
    }

    private fun configurePreviewTransform(viewWidth: Int, viewHeight: Int) {
        val tv = textureView ?: return
        if (viewWidth == 0 || viewHeight == 0) return

        // Camera sensor buffer is landscape; portrait view swaps width/height
        val bufferWidth = previewSize.height.toFloat()
        val bufferHeight = previewSize.width.toFloat()

        val scaleX = viewWidth / bufferWidth
        val scaleY = viewHeight / bufferHeight
        val scale = maxOf(scaleX, scaleY) // Center-crop aspect fill

        val scaledW = bufferWidth * scale
        val scaledH = bufferHeight * scale
        val dx = (viewWidth - scaledW) / 2f
        val dy = (viewHeight - scaledH) / 2f

        val matrix = Matrix().apply {
            setScale(scaledW / viewWidth, scaledH / viewHeight)
            postTranslate(dx, dy)
        }
        tv.setTransform(matrix)
    }

    // MARK: - Tap to Focus

    fun focusAtNormalizedPoint(normX: Float, normY: Float) {
        if (_captureState.value != CaptureState.Idle) return
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val surface = previewSurface ?: return
        val array = activeArraySize ?: return

        cameraHandler?.post {
            runCatching {
                // Map portrait view coords to landscape sensor active array
                val sensorX = (normY * array.width()).toInt().coerceIn(0, array.width() - 1)
                val sensorY = ((1f - normX) * array.height()).toInt().coerceIn(0, array.height() - 1)
                val halfSize = (minOf(array.width(), array.height()) * 0.08f).toInt().coerceAtLeast(80)

                val focusRect = Rect(
                    (sensorX - halfSize).coerceAtLeast(0),
                    (sensorY - halfSize).coerceAtLeast(0),
                    (sensorX + halfSize).coerceAtMost(array.width()),
                    (sensorY + halfSize).coerceAtMost(array.height())
                )
                val metering = arrayOf(MeteringRectangle(focusRect, MeteringRectangle.METERING_WEIGHT_MAX))

                val trigger = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(surface)
                    set(CaptureRequest.CONTROL_AF_REGIONS, metering)
                    set(CaptureRequest.CONTROL_AE_REGIONS, metering)
                    set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                }
                session.capture(trigger.build(), previewCaptureCallback, cameraHandler)

                cameraHandler?.postDelayed({
                    if (!isAccumulating) startAutoPreview()
                }, 1500L)
            }
        }
    }

    // MARK: - Capture Lifecycle

    fun handleShutterTap() {
        when (_captureState.value) {
            is CaptureState.Idle -> startCaptureFlow()
            is CaptureState.Countdown -> cancelCapture()
            is CaptureState.Capturing -> finishCapture(saveResult = true)
            is CaptureState.Processing -> Unit
        }
    }

    private fun startCaptureFlow() {
        if (cameraDevice == null || captureSession == null) {
            showBanner("Camera is not ready yet.")
            return
        }
        val timerSec = _settings.value.selfTimer.seconds
        if (timerSec > 0) {
            beginCountdown(timerSec)
        } else {
            beginExposure()
        }
    }

    private fun beginCountdown(seconds: Int) {
        var remaining = seconds
        _captureState.value = CaptureState.Countdown(remaining)

        countdownRunnable?.let { mainHandler.removeCallbacks(it) }
        val tick = object : Runnable {
            override fun run() {
                remaining -= 1
                if (remaining <= 0) {
                    countdownRunnable = null
                    beginExposure()
                } else {
                    _captureState.value = CaptureState.Countdown(remaining)
                    mainHandler.postDelayed(this, 1000L)
                }
            }
        }
        countdownRunnable = tick
        mainHandler.postDelayed(tick, 1000L)
    }

    private fun beginExposure() {
        val currentSettings = _settings.value
        val totalSeconds = currentSettings.durationSeconds
            .coerceIn(CaptureSettings.MIN_DURATION, CaptureSettings.MAX_DURATION)
            .toDouble()
        val rotation = (sensorOrientation + deviceRotationDegrees) % 360

        _livePreviewBitmap.value = null
        captureStartMs = SystemClock.elapsedRealtime()
        _captureState.value = CaptureState.Capturing(0.0, totalSeconds, 0)

        cameraHandler?.post {
            stacker.reset()
            activeSettings = currentSettings
            activeRotationDegrees = rotation
            skippedInitialFrames = 0
            lastPreviewEmitMs = 0L
            isAccumulating = true
            startLongExposureRepeatingRequest(currentSettings, totalSeconds)
        }

        progressRunnable?.let { mainHandler.removeCallbacks(it) }
        val updater = object : Runnable {
            override fun run() {
                val elapsed = (SystemClock.elapsedRealtime() - captureStartMs) / 1000.0
                if (elapsed >= totalSeconds) {
                    finishCapture(saveResult = true)
                } else {
                    val cur = _captureState.value
                    if (cur is CaptureState.Capturing) {
                        _captureState.value = cur.copy(elapsedSeconds = elapsed)
                    }
                    mainHandler.postDelayed(this, 100L)
                }
            }
        }
        progressRunnable = updater
        mainHandler.postDelayed(updater, 100L)
    }

    private fun startLongExposureRepeatingRequest(settings: CaptureSettings, totalSeconds: Double) {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val surface = previewSurface ?: return
        val readerSurface = imageReader?.surface ?: return

        runCatching {
            val template = if (supportsManualSensor) {
                CameraDevice.TEMPLATE_MANUAL
            } else {
                CameraDevice.TEMPLATE_PREVIEW
            }
            val builder = device.createCaptureRequest(template).apply {
                addTarget(surface)
                addTarget(readerSurface)

                // Lock white balance and focus so they don't drift during a 30-60s exposure
                set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
                set(CaptureRequest.CONTROL_AWB_LOCK, true)
                val focusDist = lastFocusDistance
                if (focusDist != null) {
                    set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                    set(CaptureRequest.LENS_FOCUS_DISTANCE, focusDist)
                } else {
                    set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                }

                val expRange = exposureTimeRange
                val sIsoRange = isoRange
                if (supportsManualSensor && expRange != null && sIsoRange != null) {
                    set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)

                    val desiredNs = if (totalSeconds <= 3.0) 500_000_000L else 1_000_000_000L
                    val clampedNs = desiredNs.coerceIn(expRange.lower, expRange.upper)

                    val targetISO = if (settings.autoISO) {
                        val previewDur = maxOf(lastPreviewExposureNs, 1_000_000L).toDouble()
                        val ratio = previewDur / clampedNs.toDouble()
                        // Scale preview ISO for the longer per-frame shutter, plus +3 EV night boost
                        (lastPreviewISO * ratio * 8.0).toInt().coerceIn(sIsoRange.lower, sIsoRange.upper)
                    } else {
                        settings.manualISO.coerceIn(sIsoRange.lower, sIsoRange.upper)
                    }

                    set(CaptureRequest.SENSOR_EXPOSURE_TIME, clampedNs)
                    set(CaptureRequest.SENSOR_FRAME_DURATION, clampedNs)
                    set(CaptureRequest.SENSOR_SENSITIVITY, targetISO)
                } else {
                    // Graceful fallback on devices without MANUAL_SENSOR
                    set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                    set(CaptureRequest.CONTROL_AE_LOCK, true)
                    aeCompRange?.let { range ->
                        set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, range.upper)
                    }
                }
            }

            session.stopRepeating()
            session.setRepeatingRequest(builder.build(), null, cameraHandler)
        }.onFailure { err ->
            showBanner("Exposure start failed: ${err.localizedDescriptionOrMessage()}")
            finishCapture(saveResult = false)
        }
    }

    private fun processIncomingFrame(image: android.media.Image) {
        if (!isAccumulating) return

        // Skip the very first transitional frame right after locking manual shutter
        if (skippedInitialFrames < 1) {
            skippedInitialFrames += 1
            return
        }

        val count = stacker.accumulate(image, activeSettings.mode)
        val now = SystemClock.elapsedRealtime()
        val shouldEmitPreview = (count == 1) || (now - lastPreviewEmitMs >= 500L)

        var previewBmp: Bitmap? = null
        if (shouldEmitPreview) {
            lastPreviewEmitMs = now
            previewBmp = stacker.resolveBitmap(
                mode = activeSettings.mode,
                brightnessBoostEV = activeSettings.brightnessBoostEV,
                rotationDegrees = activeRotationDegrees,
                downsample = 2
            )
        }

        mainHandler.post {
            val cur = _captureState.value
            if (cur is CaptureState.Capturing) {
                _captureState.value = cur.copy(frames = count)
            }
            if (previewBmp != null && isAccumulating) {
                _livePreviewBitmap.value = previewBmp
            }
        }
    }

    fun cancelCapture() {
        countdownRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownRunnable = null
        finishCapture(saveResult = false)
    }

    private fun finishCapture(saveResult: Boolean) {
        progressRunnable?.let { mainHandler.removeCallbacks(it) }
        progressRunnable = null

        if (!saveResult) {
            isAccumulating = false
            cameraHandler?.post {
                stacker.reset()
                startAutoPreview()
            }
            _livePreviewBitmap.value = null
            _captureState.value = CaptureState.Idle
            return
        }

        isAccumulating = false
        _captureState.value = CaptureState.Processing

        cameraHandler?.post {
            startAutoPreview()
            val finalBitmap = stacker.resolveBitmap(
                mode = activeSettings.mode,
                brightnessBoostEV = activeSettings.brightnessBoostEV,
                rotationDegrees = activeRotationDegrees,
                downsample = 1
            )
            val totalFrames = stacker.frameCount
            stacker.reset()

            if (finalBitmap != null) {
                val saveResultOutcome = GallerySaver.saveJpegToGallery(context, finalBitmap)
                mainHandler.post {
                    _livePreviewBitmap.value = null
                    _lastCapturedBitmap.value = finalBitmap
                    _captureState.value = CaptureState.Idle
                    if (saveResultOutcome.isSuccess) {
                        showBanner("Saved to Gallery ($totalFrames frames stacked)")
                    } else {
                        showBanner("Captured! Could not save to Gallery.")
                    }
                }
            } else {
                mainHandler.post {
                    _livePreviewBitmap.value = null
                    _captureState.value = CaptureState.Idle
                    showBanner("No frames captured. Try a longer exposure.")
                }
            }
        }
    }

    private fun closeCamera() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { previewSurface?.release() }
        previewSurface = null
    }

    private fun showBanner(message: String) {
        mainHandler.post {
            _statusBanner.value = message
            mainHandler.postDelayed({
                if (_statusBanner.value == message) {
                    _statusBanner.value = null
                }
            }, 3200L)
        }
    }

    private fun Throwable.localizedDescriptionOrMessage(): String =
        localizedMessage ?: message ?: "Unknown error"
}
