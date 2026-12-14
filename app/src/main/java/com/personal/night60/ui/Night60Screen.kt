package com.personal.night60.ui

import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.personal.night60.camera.Camera2Controller
import com.personal.night60.camera.GallerySaver
import com.personal.night60.engine.StabilityMonitor
import com.personal.night60.model.CaptureMode
import com.personal.night60.model.CaptureSettings
import com.personal.night60.model.CaptureState
import com.personal.night60.model.SelfTimerOption
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private val AccentAmber = Color(0xFFFFC73B)

@Composable
fun Night60Screen(
    camera: Camera2Controller,
    stability: StabilityMonitor,
    hasCameraPermission: Boolean,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit
) {
    val context = LocalContext.current
    val settings by camera.settings.collectAsState()
    val captureState by camera.captureState.collectAsState()
    val isSteady by stability.isSteady.collectAsState()
    val livePreview by camera.livePreviewBitmap.collectAsState()
    val lastCaptured by camera.lastCapturedBitmap.collectAsState()
    val statusBanner by camera.statusBanner.collectAsState()
    val lenses by camera.availableLenses.collectAsState()
    val selectedLens by camera.selectedLens.collectAsState()
    val minISO by camera.sensorMinISO.collectAsState()
    val maxISO by camera.sensorMaxISO.collectAsState()
    val perFrameText by camera.perFrameDurationText.collectAsState()
    val manualSupported by camera.manualSupported.collectAsState()

    var showProDrawer by remember { mutableStateOf(false) }
    var showPhotoReview by remember { mutableStateOf(false) }
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(focusTapOffset) {
        if (focusTapOffset != null) {
            delay(1200L)
            focusTapOffset = null
        }
    }

    val isCapturing = captureState is CaptureState.Capturing
    val isBusy = captureState != CaptureState.Idle

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        if (!hasCameraPermission) {
            PermissionDeniedContent(
                onRequestPermission = onRequestPermission,
                onOpenAppSettings = onOpenAppSettings
            )
            return@Box
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Top HUD
            TopHudBar(
                settings = settings,
                isSteady = isSteady,
                isBusy = isBusy,
                showProDrawer = showProDrawer,
                onCycleTimer = {
                    camera.updateSettings { it.copy(selfTimer = it.selfTimer.next()) }
                },
                onTogglePro = { showProDrawer = !showProDrawer }
            )

            // Viewfinder + Live Stacking Overlay
            var viewfinderSize by remember { mutableStateOf(IntSize.Zero) }
            val density = LocalDensity.current

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 6.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF0A0A0A))
                    .onSizeChanged { viewfinderSize = it }
                    .pointerInput(isBusy) {
                        detectTapGestures { offset ->
                            if (!isBusy && viewfinderSize.width > 0 && viewfinderSize.height > 0) {
                                focusTapOffset = offset
                                camera.focusAtNormalizedPoint(
                                    normX = offset.x / viewfinderSize.width.toFloat(),
                                    normY = offset.y / viewfinderSize.height.toFloat()
                                )
                            }
                        }
                    }
            ) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).also { tv ->
                            camera.attachTextureView(tv)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Live stacked image preview while capturing
                if (isCapturing && livePreview != null) {
                    val bmp = livePreview!!
                    val imgBmp = remember(bmp) { bmp.asImageBitmap() }
                    Image(
                        bitmap = imgBmp,
                        contentDescription = "Live stacked exposure preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Tap-to-focus reticle
                focusTapOffset?.let { tap ->
                    val halfPx = with(density) { 36.dp.toPx() }
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    (tap.x - halfPx).roundToInt(),
                                    (tap.y - halfPx).roundToInt()
                                )
                            }
                            .size(72.dp)
                            .border(1.5.dp, AccentAmber, RoundedCornerShape(4.dp))
                    )
                }

                // Self-timer countdown overlay
                if (captureState is CaptureState.Countdown) {
                    val remaining = (captureState as CaptureState.Countdown).remaining
                    Text(
                        text = "$remaining",
                        color = AccentAmber,
                        fontSize = 96.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                // Active capture progress badge
                if (captureState is CaptureState.Capturing) {
                    val cap = captureState as CaptureState.Capturing
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.65f))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color.Red)
                        )
                        Text(
                            text = String.format(Locale.US, "%.1fs / %.0fs", cap.elapsedSeconds, cap.totalSeconds),
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text("•", color = Color.White.copy(alpha = 0.5f))
                        Text(
                            text = "${cap.frames} frames",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Text(
                        text = "Keep phone steady • Tap shutter to finish early",
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 14.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.58f))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                // Processing indicator
                if (captureState is CaptureState.Processing) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.Black.copy(alpha = 0.78f))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(color = AccentAmber)
                        Text(
                            text = "Developing Night Photo…",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Status toast banner
                androidx.compose.animation.AnimatedVisibility(
                    visible = statusBanner != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 14.dp)
                ) {
                    statusBanner?.let { msg ->
                        Text(
                            text = msg,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.78f))
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }

                // Lens switcher pills (0.5x / 1x) when idle and multiple lenses exist
                if (!isBusy && lenses.size > 1) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        lenses.forEach { lens ->
                            val active = selectedLens?.cameraId == lens.cameraId
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(width = 42.dp, height = 30.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = if (active) 0.78f else 0.42f))
                                    .border(
                                        width = 1.dp,
                                        color = if (active) AccentAmber else Color.White.copy(alpha = 0.25f),
                                        shape = CircleShape
                                    )
                                    .clickable { camera.switchLens(lens) }
                            ) {
                                Text(
                                    text = lens.label,
                                    color = if (active) AccentAmber else Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Controls Panel
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AnimatedVisibility(visible = showProDrawer && !isBusy) {
                    ProControlsDrawer(
                        settings = settings,
                        minISO = minISO,
                        maxISO = maxISO,
                        manualSupported = manualSupported,
                        onUpdate = { transform -> camera.updateSettings(transform) }
                    )
                }

                // Mode Switcher (Night / Light Trails)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CaptureMode.entries.forEach { mode ->
                        val active = settings.mode == mode
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .clip(CircleShape)
                                .background(if (active) AccentAmber else Color.White.copy(alpha = 0.10f))
                                .clickable(enabled = !isBusy) {
                                    camera.updateSettings { it.copy(mode = mode) }
                                }
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = if (mode == CaptureMode.NIGHT) {
                                    Icons.Rounded.NightsStay
                                } else {
                                    Icons.Rounded.AutoAwesome
                                },
                                contentDescription = null,
                                tint = if (active) Color.Black else Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = mode.label,
                                color = if (active) Color.Black else Color.White.copy(alpha = 0.85f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Exposure Duration Slider (1s - 60s) + Quick Presets
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Exposure",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CaptureSettings.QUICK_PRESETS.forEach { preset ->
                                val selected = settings.durationSeconds == preset
                                Text(
                                    text = "${preset}s",
                                    color = if (selected) Color.Black else Color.White.copy(alpha = 0.88f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(if (selected) AccentAmber else Color.White.copy(alpha = 0.12f))
                                        .clickable(enabled = !isBusy) {
                                            camera.updateSettings { it.copy(durationSeconds = preset) }
                                        }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("1s", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
                        Slider(
                            value = settings.durationSeconds.toFloat(),
                            onValueChange = { v ->
                                camera.updateSettings {
                                    it.copy(
                                        durationSeconds = v.roundToInt()
                                            .coerceIn(CaptureSettings.MIN_DURATION, CaptureSettings.MAX_DURATION)
                                    )
                                }
                            },
                            valueRange = CaptureSettings.MIN_DURATION.toFloat()..CaptureSettings.MAX_DURATION.toFloat(),
                            enabled = !isBusy,
                            colors = SliderDefaults.colors(
                                thumbColor = AccentAmber,
                                activeTrackColor = AccentAmber,
                                inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp)
                        )
                        Text("60s", color = AccentAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Bottom Shutter Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Left: Cancel button while busy, or Last Photo thumbnail
                    Box(modifier = Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                        if (isBusy) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.15f))
                                    .clickable { camera.cancelCapture() }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cancel capture",
                                    tint = Color.White
                                )
                            }
                        } else if (lastCaptured != null) {
                            val bmp = lastCaptured!!
                            val thumb = remember(bmp) { bmp.asImageBitmap() }
                            Image(
                                bitmap = thumb,
                                contentDescription = "Last captured photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(1.5.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                    .clickable { showPhotoReview = true }
                            )
                        } else {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White.copy(alpha = 0.08f))
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Photo,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.3f)
                                )
                            }
                        }
                    }

                    // Center: Shutter button with circular progress ring
                    ShutterButton(
                        captureState = captureState,
                        onClick = { camera.handleShutterTap() }
                    )

                    // Right: Per-frame shutter duration readout
                    Column(
                        modifier = Modifier.width(56.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = perFrameText,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "per frame",
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }
    }

    if (showPhotoReview && lastCaptured != null) {
        val bmp = lastCaptured!!
        PhotoReviewDialog(
            bitmap = bmp,
            onDismiss = { showPhotoReview = false },
            onShare = { GallerySaver.shareBitmap(context, bmp) }
        )
    }
}

@Composable
private fun TopHudBar(
    settings: CaptureSettings,
    isSteady: Boolean,
    isBusy: Boolean,
    showProDrawer: Boolean,
    onCycleTimer: () -> Unit,
    onTogglePro: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Amber Night duration pill
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .clip(CircleShape)
                .background(AccentAmber)
                .padding(horizontal = 11.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = if (settings.mode == CaptureMode.NIGHT) {
                    Icons.Rounded.NightsStay
                } else {
                    Icons.Rounded.AutoAwesome
                },
                contentDescription = null,
                tint = Color.Black,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = "${settings.durationSeconds}s",
                color = Color.Black,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            if (settings.durationSeconds > 30) {
                Text(
                    text = "EXT",
                    color = Color.Black,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.2f))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }

        // Stability indicator
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (isSteady) Color(0xFF34C759) else Color(0xFFFF9500))
            )
            Text(
                text = if (isSteady) "Steady" else "Use Tripod",
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        // Self-timer toggle
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f))
                .clickable(enabled = !isBusy, onClick = onCycleTimer)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            val timerTint = if (settings.selfTimer == SelfTimerOption.OFF) {
                Color.White.copy(alpha = 0.75f)
            } else {
                AccentAmber
            }
            Icon(
                imageVector = Icons.Rounded.Timer,
                contentDescription = "Self timer",
                tint = timerTint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = settings.selfTimer.label,
                color = timerTint,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // Pro controls drawer button
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f))
                .clickable(enabled = !isBusy, onClick = onTogglePro)
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = "Pro controls",
                tint = if (showProDrawer) AccentAmber else Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun ProControlsDrawer(
    settings: CaptureSettings,
    minISO: Int,
    maxISO: Int,
    manualSupported: Boolean,
    onUpdate: ((CaptureSettings) -> CaptureSettings) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Night Boost", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
            Text(
                text = String.format(Locale.US, "+%.2f EV", settings.brightnessBoostEV),
                color = AccentAmber,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Slider(
            value = settings.brightnessBoostEV,
            onValueChange = { v ->
                val snapped = (v * 4f).roundToInt() / 4f
                onUpdate { it.copy(brightnessBoostEV = snapped.coerceIn(0f, 3f)) }
            },
            valueRange = 0f..3f,
            colors = SliderDefaults.colors(
                thumbColor = AccentAmber,
                activeTrackColor = AccentAmber,
                inactiveTrackColor = Color.White.copy(alpha = 0.22f)
            )
        )

        if (manualSupported) {
            HorizontalDivider(color = Color.White.copy(alpha = 0.15f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Auto Night ISO", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                Switch(
                    checked = settings.autoISO,
                    onCheckedChange = { checked -> onUpdate { it.copy(autoISO = checked) } },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = AccentAmber
                    )
                )
            }

            if (!settings.autoISO) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "ISO ${settings.manualISO}",
                        color = AccentAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(72.dp)
                    )
                    Slider(
                        value = settings.manualISO.toFloat(),
                        onValueChange = { v ->
                            onUpdate { it.copy(manualISO = v.roundToInt().coerceIn(minISO, maxISO)) }
                        },
                        valueRange = minISO.toFloat()..maxISO.toFloat().coerceAtLeast(minISO + 50f),
                        colors = SliderDefaults.colors(
                            thumbColor = AccentAmber,
                            activeTrackColor = AccentAmber,
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ShutterButton(
    captureState: CaptureState,
    onClick: () -> Unit
) {
    val isCapturing = captureState is CaptureState.Capturing
    val isCountdown = captureState is CaptureState.Countdown
    val isProcessing = captureState is CaptureState.Processing

    val progress = if (captureState is CaptureState.Capturing && captureState.totalSeconds > 0.0) {
        (captureState.elapsedSeconds / captureState.totalSeconds).toFloat().coerceIn(0f, 1f)
    } else {
        0f
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(78.dp)
            .clip(CircleShape)
            .clickable(enabled = !isProcessing, onClick = onClick)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 4.dp.toPx()
            drawCircle(
                color = Color.White.copy(alpha = 0.35f),
                style = Stroke(width = strokePx)
            )
            if (isCapturing) {
                drawArc(
                    color = AccentAmber,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        if (isCapturing) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Red)
            )
        } else if (isCountdown) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(AccentAmber)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(AccentAmber)
            )
        }
    }
}

@Composable
private fun PermissionDeniedContent(
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.CameraAlt,
            contentDescription = null,
            tint = AccentAmber,
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Camera Access Required",
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Night60 needs camera access to capture long-exposure night photos up to 60 seconds.",
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = onRequestPermission,
            colors = ButtonDefaults.buttonColors(containerColor = AccentAmber, contentColor = Color.Black)
        ) {
            Text("Grant Camera Permission", fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onOpenAppSettings) {
            Text("Open App Settings", color = Color.White.copy(alpha = 0.8f))
        }
    }
}
