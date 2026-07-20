package com.example.footballcam

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Range
import android.view.LayoutInflater
import android.view.ScaleGestureDetector
import android.widget.Button
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.activity.result.contract.ActivityResultContracts
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Sideline camera:
 *  - Tap REC to start recording, tap again to stop
 *  - On stop -> "Save this clip?" Yes / No dialog
 *  - Pinch on the preview to zoom in/out
 *  - Gear icon -> pick recording quality (SD/HD/FHD/4K) and frame rate (30/60fps)
 *    Settings apply the next time you start recording (locked while recording is active).
 */
class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var recordButton: Button
    private lateinit var settingsButton: Button
    private lateinit var timerText: TextView
    private lateinit var zoomText: TextView

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var isRecording = false

    // Current capture settings — changed via the settings dialog, applied on next bind.
    private var selectedQuality: Quality = Quality.FHD
    private var selectedFps: Int = 30

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            val camOk = grants[Manifest.permission.CAMERA] == true
            val micOk = grants[Manifest.permission.RECORD_AUDIO] == true
            if (camOk && micOk) {
                startCamera()
            } else {
                Toast.makeText(this, "Camera and microphone permissions are required", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.previewView)
        recordButton = findViewById(R.id.recordButton)
        settingsButton = findViewById(R.id.settingsButton)
        timerText = findViewById(R.id.timerText)
        zoomText = findViewById(R.id.zoomText)

        recordButton.setOnClickListener {
            if (isRecording) stopRecording() else startRecording()
        }

        settingsButton.setOnClickListener {
            if (isRecording) {
                Toast.makeText(this, "Stop recording before changing settings", Toast.LENGTH_SHORT).show()
            } else {
                showSettingsDialog()
            }
        }

        setupPinchToZoom()

        if (hasPermissions()) {
            startCamera()
        } else {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            )
        }
    }

    private fun hasPermissions(): Boolean {
        val cam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
        return cam == PackageManager.PERMISSION_GRANTED && mic == PackageManager.PERMISSION_GRANTED
    }

    // ---------- Camera setup ----------

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            cameraProvider = cameraProviderFuture.get()
            bindCameraUseCases()
        }, ContextCompat.getMainExecutor(this))
    }

    /** (Re)binds preview + video capture using the currently selected quality/fps. Safe to call again after settings change. */
    private fun bindCameraUseCases() {
        val provider = cameraProvider ?: return

        val preview = androidx.camera.core.Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }

        val qualitySelector = QualitySelector.from(
            selectedQuality,
            FallbackStrategy.lowerQualityOrHigherThan(selectedQuality)
        )
        val recorder = Recorder.Builder()
            .setQualitySelector(qualitySelector)
            .build()

        val videoCaptureBuilder = VideoCapture.Builder(recorder)
        Camera2Interop.Extender(videoCaptureBuilder).setCaptureRequestOption(
            CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
            Range(selectedFps, selectedFps)
        )
        videoCapture = videoCaptureBuilder.build()

        val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

        try {
            provider.unbindAll()
            camera = provider.bindToLifecycle(this, cameraSelector, preview, videoCapture)
            // Reset zoom display when we rebind (new Camera instance = zoom ratio reset to 1.0x)
            zoomText.text = "1.0x"
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to start camera: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ---------- Zoom ----------

    private fun setupPinchToZoom() {
        val scaleGestureDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val cam = camera ?: return true
                    val zoomState = cam.cameraInfo.zoomState.value ?: return true
                    val currentRatio = zoomState.zoomRatio
                    val newRatio = (currentRatio * detector.scaleFactor)
                        .coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                    cam.cameraControl.setZoomRatio(newRatio)
                    zoomText.text = String.format(Locale.US, "%.1fx", newRatio)
                    return true
                }
            }
        )

        previewView.setOnTouchListener { _, event ->
            scaleGestureDetector.onTouchEvent(event)
            true
        }
    }

    // ---------- Settings dialog (quality + fps) ----------

    private fun showSettingsDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)
        val qualityGroup = dialogView.findViewById<RadioGroup>(R.id.qualityRadioGroup)
        val fpsGroup = dialogView.findViewById<RadioGroup>(R.id.fpsRadioGroup)

        // Pre-select current settings
        val qualityButtonId = when (selectedQuality) {
            Quality.SD -> R.id.qualitySD
            Quality.HD -> R.id.qualityHD
            Quality.FHD -> R.id.qualityFHD
            Quality.UHD -> R.id.qualityUHD
            else -> R.id.qualityFHD
        }
        dialogView.findViewById<RadioButton>(qualityButtonId).isChecked = true

        val fpsButtonId = if (selectedFps == 60) R.id.fps60 else R.id.fps30
        dialogView.findViewById<RadioButton>(fpsButtonId).isChecked = true

        AlertDialog.Builder(this)
            .setTitle("Recording settings")
            .setView(dialogView)
            .setPositiveButton("Apply") { dialog, _ ->
                selectedQuality = when (qualityGroup.checkedRadioButtonId) {
                    R.id.qualitySD -> Quality.SD
                    R.id.qualityHD -> Quality.HD
                    R.id.qualityFHD -> Quality.FHD
                    R.id.qualityUHD -> Quality.UHD
                    else -> Quality.FHD
                }
                selectedFps = when (fpsGroup.checkedRadioButtonId) {
                    R.id.fps60 -> 60
                    else -> 30
                }
                bindCameraUseCases()
                Toast.makeText(
                    this,
                    "Applied: ${qualityLabel(selectedQuality)} @ ${selectedFps}fps",
                    Toast.LENGTH_SHORT
                ).show()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel") { dialog, _ -> dialog.dismiss() }
            .show()
    }

    private fun qualityLabel(quality: Quality): String = when (quality) {
        Quality.SD -> "SD"
        Quality.HD -> "HD"
        Quality.FHD -> "Full HD"
        Quality.UHD -> "4K"
        else -> "Unknown"
    }

    // ---------- Recording ----------

    private fun startRecording() {
        val capture = videoCapture ?: return

        val name = "FootballCam_" +
            SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).format(System.currentTimeMillis())

        val contentValues = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FootballCam")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }

        val outputOptions = MediaStoreOutputOptions.Builder(
            contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        )
            .setContentValues(contentValues)
            .build()

        val pending = capture.output
            .prepareRecording(this, outputOptions)
            .apply {
                if (ContextCompat.checkSelfPermission(
                        this@MainActivity, Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    withAudioEnabled()
                }
            }

        settingsButton.isEnabled = false

        activeRecording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    isRecording = true
                    recordButton.text = "STOP"
                    timerText.visibility = TextView.VISIBLE
                }
                is VideoRecordEvent.Finalize -> {
                    isRecording = false
                    recordButton.text = "REC"
                    timerText.visibility = TextView.INVISIBLE
                    settingsButton.isEnabled = true
                    if (!event.hasError()) {
                        promptSaveOrDiscard(event.outputResults.outputUri)
                    } else {
                        Toast.makeText(
                            this,
                            "Recording error: ${event.error}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                else -> Unit
            }
        }
    }

    private fun stopRecording() {
        activeRecording?.stop()
        activeRecording = null
    }

    private fun promptSaveOrDiscard(uri: Uri) {
        AlertDialog.Builder(this)
            .setTitle("Save this clip?")
            .setMessage("Keep this recording or discard it?")
            .setCancelable(false)
            .setPositiveButton("Yes") { dialog, _ ->
                Toast.makeText(this, "Clip saved", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton("No") { dialog, _ ->
                deleteClip(uri)
                dialog.dismiss()
            }
            .show()
    }

    private fun deleteClip(uri: Uri) {
        try {
            contentResolver.delete(uri, null, null)
            Toast.makeText(this, "Clip discarded", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Could not delete clip: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}