package com.app.hihlo.ui.home.activity

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun buildCameraUi() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            clipChildren = false
            clipToPadding = false
        }
        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        root.addView(previewView, FrameLayout.LayoutParams(-1, -1))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
            setBackgroundColor(0x33000000)
        }
        top.addView(actionButton("✕") { finish() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        top.addView(TextView(this).apply {
            text = "Create"
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = android.view.Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        top.addView(actionButton("Drafts") { openSavedDrafts() },
            LinearLayout.LayoutParams(dp(64), dp(48)))
        val flash = actionButton("⚡") {
            val enabled = camera?.cameraInfo?.torchState?.value != 1
            camera?.cameraControl?.enableTorch(enabled)
        }
        top.addView(flash, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(top, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(16))
            setBackgroundColor(0xD9000000.toInt())
        }

        val modes = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
        }
        val modeNames = listOf("POST", "STORY", "REEL", "INSTANT", "LIVE")
        modeNames.forEach { label ->
            val modeButton = TextView(this).apply {
                text = label
                textSize = 11f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                gravity = android.view.Gravity.CENTER
                setTextColor(if (label == "POST") 0xFFFFD54F.toInt() else 0xFFFFFFFF.toInt())
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedMode = label.lowercase()
                    modeLabel.text = "$label MODE"
                    for (index in 0 until modes.childCount) {
                        val child = modes.getChildAt(index) as? TextView ?: continue
                        val selected = child.text.toString() == label
                        child.setTextColor(if (selected) 0xFFFFD54F.toInt() else 0xFFFFFFFF.toInt())
                        child.background = if (selected) android.graphics.drawable.GradientDrawable().apply {
                            setColor(0x33FFD54F)
                            cornerRadius = dp(18).toFloat()
                        } else null
                    }
                    if (selectedMode == "live") {
                        Toast.makeText(this@CreateCameraActivity,
                            "Live streaming needs a server session; camera preview is ready.",
                            Toast.LENGTH_LONG).show()
                    }
                }
            }
            modes.addView(modeButton, LinearLayout.LayoutParams(-2, dp(42)))
        }
        val modeScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            addView(modes, ViewGroup.LayoutParams(-2, -2))
        }
        bottom.addView(modeScroll, LinearLayout.LayoutParams(-1, dp(46)))

        modeLabel = TextView(this).apply {
            text = "POST MODE  •  Tap to capture  •  Hold to record"
            textSize = 11f
            setTextColor(0xFFE0E0E0.toInt())
            gravity = android.view.Gravity.CENTER
            setPadding(0, dp(2), 0, dp(8))
        }
        bottom.addView(modeLabel, LinearLayout.LayoutParams(-1, dp(28)))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
        }
        controls.addView(actionButton("Gallery") {
            galleryLauncher.launch(Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                addCategory(Intent.CATEGORY_OPENABLE)
            })
        }, LinearLayout.LayoutParams(dp(88), dp(54)))

        captureButton = Button(this).apply {
            text = "●"
            textSize = 28f
            setTextColor(0xFFFFFFFF.toInt())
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
        val captureParams = LinearLayout.LayoutParams(dp(72), dp(60)).apply {
            marginStart = dp(24)
            marginEnd = dp(24)
        }
        controls.addView(captureButton, captureParams)
        controls.addView(actionButton("Flip") { switchCamera() },
            LinearLayout.LayoutParams(dp(88), dp(54)))
        bottom.addView(controls, LinearLayout.LayoutParams(-1, dp(64)))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            top.setPadding(dp(16), dp(10) + systemBars.top, dp(16), dp(8))
            bottom.setPadding(dp(12), dp(10), dp(12), dp(16) + systemBars.bottom)
            insets
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        textSize = 13f
        setTextColor(-1)
        setBackgroundColor(0x33000000)
        setOnClickListener { action() }
    }

    private fun openSavedDrafts() {
        val prefs = getSharedPreferences("creator_studio", MODE_PRIVATE)
        val drafts = try { org.json.JSONArray(prefs.getString("saved_drafts", "[]")) }
            catch (_: Exception) { org.json.JSONArray() }
        if (drafts.length() == 0) {
            Toast.makeText(this, "No saved drafts", Toast.LENGTH_SHORT).show()
            return
        }
        val latest = drafts.getJSONObject(drafts.length() - 1)
        startActivityForResult(Intent(this, CreatorStudioActivity::class.java).apply {
            putExtra(CreatorStudioActivity.EXTRA_URI, latest.optString("uri"))
            putExtra(CreatorStudioActivity.EXTRA_MODE, latest.optString("mode", "post"))
            putExtra(CreatorStudioActivity.EXTRA_TYPE, latest.optString("type", "I"))
            putExtra(CreatorStudioActivity.EXTRA_AUTO_DRAFTS, true)
        }, STUDIO_REQUEST)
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
        // Every captured or gallery-selected asset enters the Creator Studio first.
        startActivityForResult(Intent(this, CreatorStudioActivity::class.java).apply {
            putExtra(CreatorStudioActivity.EXTRA_URI, localUri.toString())
            putExtra(CreatorStudioActivity.EXTRA_MODE, mode)
            putExtra(CreatorStudioActivity.EXTRA_TYPE, if (isVideo) "V" else "I")
        }, STUDIO_REQUEST)
    }

    @Deprecated("Activity result compatibility with camera-to-editor flow")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != STUDIO_REQUEST) return
        if (resultCode == RESULT_OK && data != null) {
            val uri = data.getStringExtra(CreatorStudioActivity.EXTRA_URI) ?: return
            setResult(RESULT_OK, Intent().apply {
                putExtra(EXTRA_MEDIA_URI, uri)
                putExtra(EXTRA_MODE, data.getStringExtra(CreatorStudioActivity.EXTRA_MODE) ?: selectedMode)
                putExtra(EXTRA_MEDIA_TYPE, data.getStringExtra(CreatorStudioActivity.EXTRA_TYPE) ?: "I")
                putExtra(CreatorStudioActivity.EXTRA_CAPTION, data.getStringExtra(CreatorStudioActivity.EXTRA_CAPTION))
                putExtra(CreatorStudioActivity.EXTRA_STICKER, data.getStringExtra(CreatorStudioActivity.EXTRA_STICKER))
                putExtra(CreatorStudioActivity.EXTRA_FILTER, data.getStringExtra(CreatorStudioActivity.EXTRA_FILTER))
                putExtra(CreatorStudioActivity.EXTRA_MUSIC, data.getStringExtra(CreatorStudioActivity.EXTRA_MUSIC))
            })
            finish()
        }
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
        private const val STUDIO_REQUEST = 9021\n        const val MODE_POST = "post"
    }
}
