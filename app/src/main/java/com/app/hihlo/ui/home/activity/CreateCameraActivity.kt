package com.app.hihlo.ui.home.activity

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Full-screen create camera entry point. Captures media locally and returns the
 * selected file + creation mode to HomeActivity; upload/editor ownership stays
 * with the existing app flows.
 */
class CreateCameraActivity : AppCompatActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var captureButton: Button
    private lateinit var modeLabel: TextView
    private lateinit var cameraExecutor: ExecutorService
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var camera: Camera? = null
    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var selectedMode = MODE_POST
    private var isRecording = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result[Manifest.permission.CAMERA] == true) bindCamera()
        else {
            Toast.makeText(this, "Camera permission is required", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private val galleryLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) result.data?.data?.let { returnMedia(it, selectedMode) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraExecutor = Executors.newSingleThreadExecutor()
        buildCameraUi()
        val required = buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.RECORD_AUDIO)
        }
        val missing = required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) bindCamera() else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun buildCameraUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        root.addView(previewView, FrameLayout.LayoutParams(-1, -1))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(18, 42, 18, 12)
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        top.addView(actionButton("✕") { finish() }, LinearLayout.LayoutParams(52, 52))
        top.addView(TextView(this).apply {
            text = "Create"
            textSize = 20f
            setTextColor(-1)
            gravity = android.view.Gravity.CENTER
        }, LinearLayout.LayoutParams(0, 52, 1f))
        val flash = actionButton("⚡") {
            val enabled = camera?.cameraInfo?.torchState?.value != 1
            camera?.cameraControl?.enableTorch(enabled)
        }
        top.addView(flash, LinearLayout.LayoutParams(52, 52))
        root.addView(top, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(16, 12, 16, 28)
            setBackgroundColor(0x66000000)
        }
        val modes = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
        }
        listOf("POST", "STORY", "REEL", "INSTANT", "LIVE").forEach { label ->
            val b = Button(this).apply {
                text = label
                textSize = 11f
                setTextColor(-1)
                setBackgroundColor(0x00000000)
                setOnClickListener {
                    selectedMode = label.lowercase()
                    modeLabel.text = "$label mode"
                    captureButton.text = if (selectedMode == MODE_POST || selectedMode == "story") "●" else "●"
                    if (selectedMode == "live") {
                        Toast.makeText(this@CreateCameraActivity, "Live streaming needs a server session; camera preview is ready.", Toast.LENGTH_LONG).show()
                    }
                }
            }
            modes.addView(b, LinearLayout.LayoutParams(0, 48, 1f))
        }
        bottom.addView(modes, LinearLayout.LayoutParams(-1, -2))
        modeLabel = TextView(this).apply {
            text = "POST mode"
            textSize = 12f
            setTextColor(-1)
            gravity = android.view.Gravity.CENTER
        }
        bottom.addView(modeLabel, LinearLayout.LayoutParams(-1, 28))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
        }
        controls.addView(actionButton("Gallery") { galleryLauncher.launch(Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                addCategory(Intent.CATEGORY_OPENABLE)
            }) },
            LinearLayout.LayoutParams(90, 64))
        captureButton = Button(this).apply {
            text = "●"
            textSize = 28f
            setTextColor(-1)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFE94078.toInt()))
            setOnClickListener { capturePhoto() }
            setOnLongClickListener {
                startVideoRecording()
                true
            }
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_UP && isRecording) stopVideoRecording()
                false
            }
        }
        controls.addView(captureButton, LinearLayout.LayoutParams(88, 64))
        controls.addView(actionButton("Flip") { switchCamera() },
            LinearLayout.LayoutParams(90, 64))
        bottom.addView(controls, LinearLayout.LayoutParams(-1, 76))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
        setContentView(root)
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        textSize = 13f
        setTextColor(-1)
        setBackgroundColor(0x33000000)
        setOnClickListener { action() }
    }

    private fun bindCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.HD))
                .build()
            videoCapture = VideoCapture.withOutput(recorder)
            val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, selector, preview, imageCapture, videoCapture)
            } catch (error: Exception) {
                Toast.makeText(this, "Unable to start camera: ${error.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun capturePhoto() {
        if (isRecording) return
        val output = File(cacheDir, "create_${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(output).build()
        imageCapture?.takePicture(options, ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                    returnMedia(Uri.fromFile(output), selectedMode)
                }
                override fun onError(exception: ImageCaptureException) {
                    Toast.makeText(this@CreateCameraActivity, "Photo capture failed", Toast.LENGTH_SHORT).show()
                }
            })
    }

    private fun startVideoRecording() {
        val capture = videoCapture ?: return
        if (isRecording) return
        val file = File(cacheDir, "create_${System.currentTimeMillis()}.mp4")
        val options = FileOutputOptions.Builder(file).build()
        var pending = capture.output.prepareRecording(this, options)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            pending = pending.withAudioEnabled()
        }
        recording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    isRecording = true
                    captureButton.text = "■"
                }
                is VideoRecordEvent.Finalize -> {
                    isRecording = false
                    captureButton.text = "●"
                    if (!event.hasError() && file.exists() && file.length() > 0) {
                        returnMedia(Uri.fromFile(file), selectedMode)
                    } else {
                        Toast.makeText(this, "Video recording failed", Toast.LENGTH_SHORT).show()
                    }
                    recording = null
                }
            }
        }
    }

    private fun stopVideoRecording() {
        recording?.stop()
        isRecording = false
    }

    private fun switchCamera() {
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK)
            CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        bindCamera()
    }

    private fun returnMedia(uri: Uri, mode: String) {
        val mime = contentResolver.getType(uri).orEmpty()
        val isVideo = mime.startsWith("video/") || uri.toString().endsWith(".mp4", true) ||
            uri.toString().endsWith(".mov", true)
        val localUri = if (uri.scheme == "file") uri else {
            val suffix = if (isVideo) ".mp4" else ".jpg"
            val copy = File(cacheDir, "create_gallery_" + System.currentTimeMillis() + suffix)
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    copy.outputStream().use { output -> input.copyTo(output) }
                }
                Uri.fromFile(copy)
            } catch (_: Exception) {
                Toast.makeText(this, "Unable to read selected media", Toast.LENGTH_SHORT).show()
                return
            }
        }
        setResult(RESULT_OK, Intent().apply {
            putExtra(EXTRA_MEDIA_URI, localUri.toString())
            putExtra(EXTRA_MODE, mode)
            putExtra(EXTRA_MEDIA_TYPE, if (isVideo) "V" else "I")
        })
        finish()
    }

    override fun onDestroy() {
        recording?.stop()
        cameraExecutor.shutdown()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_MEDIA_URI = "create_media_uri"
        const val EXTRA_MODE = "create_mode"
        const val EXTRA_MEDIA_TYPE = "create_media_type"
        const val MODE_POST = "post"
    }
}
