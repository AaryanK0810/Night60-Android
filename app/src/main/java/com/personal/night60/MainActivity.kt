package com.personal.night60

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import com.personal.night60.camera.Camera2Controller
import com.personal.night60.engine.StabilityMonitor
import com.personal.night60.model.CaptureState
import com.personal.night60.ui.Night60Screen

class MainActivity : ComponentActivity() {

    private lateinit var cameraController: Camera2Controller
    private lateinit var stabilityMonitor: StabilityMonitor
    private var hasCameraPermission by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasCameraPermission = grants[Manifest.permission.CAMERA] == true ||
            isCameraGranted()
        if (hasCameraPermission) {
            cameraController.start()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        cameraController = Camera2Controller(applicationContext)
        stabilityMonitor = StabilityMonitor(applicationContext)
        hasCameraPermission = isCameraGranted()

        if (!hasCameraPermission) {
            requestRequiredPermissions()
        }

        val darkColors = darkColorScheme(
            primary = Color(0xFFFFC73B),
            background = Color.Black,
            surface = Color(0xFF121212)
        )

        setContent {
            MaterialTheme(colorScheme = darkColors) {
                val captureState by cameraController.captureState.collectAsState()

                LaunchedEffect(captureState) {
                    if (captureState != CaptureState.Idle) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }

                Night60Screen(
                    camera = cameraController,
                    stability = stabilityMonitor,
                    hasCameraPermission = hasCameraPermission,
                    onRequestPermission = { requestRequiredPermissions() },
                    onOpenAppSettings = { openAppSettings() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasCameraPermission = isCameraGranted()
        stabilityMonitor.start()
        if (hasCameraPermission) {
            cameraController.start()
        }
    }

    override fun onPause() {
        stabilityMonitor.stop()
        cameraController.stop()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onPause()
    }

    private fun isCameraGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestRequiredPermissions() {
        val perms = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        )
        startActivity(intent)
    }
}
