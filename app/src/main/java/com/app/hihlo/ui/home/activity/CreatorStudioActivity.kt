package com.app.hihlo.ui.home.activity

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.net.Uri
import android.media.MediaPlayer
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.transformer.BitmapOverlay
import androidx.media3.transformer.OverlayEffect
import androidx.media3.transformer.Effects
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ExportException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * Local creator workspace. Preview tools are non-destructive; publishing hands the
 * original media to the app's existing upload/editor flow.
 */
class CreatorStudioActivity : AppCompatActivity() {
    private lateinit var mediaUri: Uri
    private var mediaType = "I"
    private var mode = "post"
    private var filterName = "Original"
    private var caption = ""
    private var sticker = ""
    private var musicUri: Uri? = null
    private var player: ExoPlayer? = null
    private var musicPlayer: MediaPlayer? = null
    private var transformer: Transformer? = null
    private var isExporting = false
    private var filterOverlay: View? = null
    private lateinit var drawingLayer: DrawingLayer
    private lateinit var previewFrame: FrameLayout
    private lateinit var overlay: TextView
    private lateinit var filterStrip: LinearLayout
    private lateinit var musicLabel: TextView
    private val prefs by lazy { getSharedPreferences("creator_studio", MODE_PRIVATE) }

    private val musicPicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            try { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            musicUri = it
            musicLabel.text = "♫ " + (it.lastPathSegment?.substringAfterLast('/') ?: "Audio selected") + " · tap to preview"
            prepareMusicPreview(it)
        }
    }

    private val trimLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val trimmed = result.data?.getStringExtra("cropped_video_uri_extra")
                ?: result.data?.getStringExtra("EXTRA_CROPPED_URI")
            if (!trimmed.isNullOrBlank()) {
                mediaUri = trimmed.toUri()
                showPreview()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.getStringExtra(EXTRA_URI) ?: run { finish(); return }
        mediaUri = uri.toUri()
        mediaType = intent.getStringExtra(EXTRA_TYPE) ?: "I"
        mode = intent.getStringExtra(EXTRA_MODE) ?: "post"
        caption = intent.getStringExtra(EXTRA_CAPTION).orEmpty()
        sticker = intent.getStringExtra(EXTRA_STICKER).orEmpty()
        filterName = intent.getStringExtra(EXTRA_FILTER) ?: "Original"
        musicUri = intent.getStringExtra(EXTRA_MUSIC)?.takeIf { it.isNotBlank() }?.toUri()
        buildUi()
        showPreview()
        if (intent.getBooleanExtra(EXTRA_AUTO_DRAFTS, false)) showDrafts()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        header.addView(text("‹", 30f).apply { setOnClickListener { finish() } },
            LinearLayout.LayoutParams(dp(44), dp(48)))
        header.addView(text("Edit ${mode.uppercase()}", 18f, true), LinearLayout.LayoutParams(0, dp(48), 1f))
        header.addView(text("Drafts", 13f).apply { setOnClickListener { showDrafts() } })
        header.addView(text("Save", 13f, true).apply {
            setTextColor(0xFFFFD54F.toInt())
            setOnClickListener { saveDraft(); Toast.makeText(this@CreatorStudioActivity, "Draft saved", Toast.LENGTH_SHORT).show() }
        }, LinearLayout.LayoutParams(dp(56), dp(48)))

        previewFrame = FrameLayout(this).apply { setBackgroundColor(0xFF171717.toInt()) }
        val previewParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
            setMargins(dp(12), dp(4), dp(12), dp(4))
        }
        overlay = TextView(this).apply {
            textSize = 27f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setShadowLayer(8f, 1f, 2f, Color.BLACK)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(16))
        }
        val actions = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
        }
        actions.addView(tool("Trim") { openTrimmer() })
        actions.addView(tool("Music") { musicPicker.launch(arrayOf("audio/*")) })
        actions.addView(tool("Text") { editCaption() })
        actions.addView(tool("Stickers") { chooseSticker() })
        actions.addView(tool("Draw") { chooseDrawingColor() })
        tools.addView(actions)
        musicLabel = text("♫ Add music", 12f).apply {
            setTextColor(0xFFDDDDDD.toInt())
            setOnClickListener {
                if (musicUri == null) musicPicker.launch(arrayOf("audio/*")) else toggleMusicPreview()
            }
        }
        tools.addView(musicLabel)
        tools.addView(text("Filters  ·  Preview", 12f, true).apply {
            setTextColor(0xFFFFD54F.toInt())
            setPadding(0, dp(8), 0, dp(4))
        })
        filterStrip = LinearLayout(this).apply { gravity = Gravity.CENTER }
        listOf("Original", "Warm", "Cool", "Mono", "Fade", "Vivid").forEach { name ->
            filterStrip.addView(tool(name) { applyFilter(name) })
        }
        tools.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(filterStrip)
        })
        val publish = Button(this).apply {
            text = "Export & Continue"
            setTextColor(Color.WHITE)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFE94078.toInt()))
            setOnClickListener { exportAndContinue(this) }
        }
        tools.addView(publish, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })

        root.addView(header)
        root.addView(previewFrame, previewParams)
        root.addView(tools, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    private fun text(value: String, size: Float, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER_VERTICAL
        if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    private fun tool(label: String, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 11f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xFF292929.toInt())
            cornerRadius = dp(18).toFloat()
        }
        setOnClickListener { action() }
        val p = LinearLayout.LayoutParams(-2, dp(42))
        p.setMargins(dp(3), dp(2), dp(3), dp(2))
        layoutParams = p
    }

    private fun showPreview() {
        player?.release()
        previewFrame.removeAllViews()
        if (mediaType == "V") {
            val playerView = PlayerView(this).apply {
                useController = true
                layoutParams = FrameLayout.LayoutParams(-1, -1)
            }
            player = ExoPlayer.Builder(this).build().also {
                playerView.player = it
                it.setMediaItem(MediaItem.fromUri(mediaUri))
                it.repeatMode = Player.REPEAT_MODE_ONE
                it.prepare()
                it.playWhenReady = true
            }
            previewFrame.addView(playerView)
        } else {
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageURI(mediaUri)
                layoutParams = FrameLayout.LayoutParams(-1, -1)
            }
            previewFrame.addView(image)
        }
        filterOverlay = View(this).apply { visibility = if (mediaType == "V") View.VISIBLE else View.GONE }
        previewFrame.addView(filterOverlay, FrameLayout.LayoutParams(-1, -1))
        drawingLayer = DrawingLayer()
        previewFrame.addView(drawingLayer, FrameLayout.LayoutParams(-1, -1))
        overlay.text = listOf(caption, sticker).filter { it.isNotBlank() }.joinToString("\n")
        previewFrame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        applyFilter(filterName)
    }

    private fun applyFilter(name: String) {
        filterName = name
        val image = previewFrame.getChildAt(0) as? ImageView
        val matrix = ColorMatrix()
        when (name) {
            "Warm" -> matrix.set(floatArrayOf(1.12f,0f,0f,0f,18f, 0f,1.02f,0f,0f,5f, 0f,0f,0.88f,0f,-4f, 0f,0f,0f,1f,0f))
            "Cool" -> matrix.set(floatArrayOf(0.92f,0f,0f,0f,0f, 0f,1f,0f,0f,0f, 0f,0f,1.12f,0f,12f, 0f,0f,0f,1f,0f))
            "Mono" -> matrix.setSaturation(0f)
            "Fade" -> { matrix.setSaturation(0.65f); matrix.postConcat(ColorMatrix(floatArrayOf(0.9f,0f,0f,0f,18f, 0f,0.9f,0f,0f,18f, 0f,0f,0.9f,0f,18f, 0f,0f,0f,1f,0f))) }
            "Vivid" -> { matrix.setSaturation(1.45f) }
        }
        if (image != null) {
            image.colorFilter = if (name == "Original") null else ColorMatrixColorFilter(matrix)
        } else {
            val tint = when (name) {
                "Warm" -> 0x33FF9A42
                "Cool" -> 0x334499FF
                "Mono" -> 0x66555555
                "Fade" -> 0x22D8C8B8
                "Vivid" -> 0x11FF3355
                else -> Color.TRANSPARENT
            }
            filterOverlay?.setBackgroundColor(tint.toInt())
        }
    }

    private fun editCaption() {
        val input = EditText(this).apply { setText(caption); hint = "Write something..." }
        AlertDialog.Builder(this).setTitle("Add text").setView(input)
            .setPositiveButton("Apply") { _, _ -> caption = input.text.toString(); showOverlay() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun chooseSticker() {
        val options = arrayOf("❤️", "✨", "🔥", "😂", "😍", "🎉", "📍", "☀️")
        AlertDialog.Builder(this).setTitle("Choose sticker")
            .setItems(options) { _, which -> sticker = options[which]; showOverlay() }.show()
    }

    private fun chooseDrawingColor() {
        val colors = arrayOf("White", "Yellow", "Pink", "Cyan")
        val values = intArrayOf(Color.WHITE, Color.YELLOW, 0xFFFF77AA.toInt(), Color.CYAN)
        AlertDialog.Builder(this).setTitle("Drawing brush color").setItems(colors) { _, which ->
            drawingLayer.setBrushColor(values[which])
            drawingLayer.isDrawingEnabled = true
            Toast.makeText(this, "Draw on the preview with your finger", Toast.LENGTH_SHORT).show()
        }.show()
    }

    private fun prepareMusicPreview(uri: Uri) {
        musicPlayer?.release()
        musicPlayer = try {
            MediaPlayer().apply {
                setDataSource(this@CreatorStudioActivity, uri)
                setOnPreparedListener { it.start() }
                setOnErrorListener { _, _, _ ->
                    Toast.makeText(this@CreatorStudioActivity, "Unable to preview this audio", Toast.LENGTH_SHORT).show()
                    true
                }
                prepareAsync()
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to open selected audio", Toast.LENGTH_SHORT).show()
            null
        }
    }

    private fun toggleMusicPreview() {
        val audio = musicPlayer
        if (audio == null) {
            musicUri?.let { prepareMusicPreview(it) }
            return
        }
        try {
            if (audio.isPlaying) audio.pause() else audio.start()
        } catch (_: Exception) { }
    }

    private inner class DrawingLayer : View(this@CreatorStudioActivity) {
        private val path = Path()
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(5).toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        var isDrawingEnabled = false
        fun setBrushColor(color: Int) { brush.color = color; invalidate() }
        override fun onDraw(canvas: Canvas) { super.onDraw(canvas); canvas.drawPath(path, brush) }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!isDrawingEnabled) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { path.moveTo(event.x, event.y); invalidate(); return true }
                MotionEvent.ACTION_MOVE -> { path.lineTo(event.x, event.y); invalidate(); return true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { invalidate(); return true }
            }
            return true
        }
    }

    private fun showOverlay() {
        overlay.text = listOf(caption, sticker).filter { it.isNotBlank() }.joinToString("\n")
    }

    private fun openTrimmer() {
        if (mediaType != "V") {
            Toast.makeText(this, "Trim is available for videos", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent().setClassName(packageName, "com.app.hihlo.ui.trim_video.TrimVideoActivity")
            .putExtra("videoUrl", mediaUri.toString())
        trimLauncher.launch(intent)
    }

    private fun saveDraft() {
        // Cache files may be evicted by Android; keep a private persistent copy for drafts.
        try {
            val source = File(mediaUri.path ?: "")
            if (source.exists()) {
                val draftDir = File(filesDir, "creator_drafts").apply { mkdirs() }
                val extension = if (mediaType == "V") ".mp4" else ".jpg"
                val target = File(draftDir, "draft_${System.currentTimeMillis()}$extension")
                source.copyTo(target, overwrite = true)
                mediaUri = Uri.fromFile(target)
            }
        } catch (_: Exception) { }
        val all = try { JSONArray(prefs.getString(KEY_DRAFTS, "[]")) } catch (_: Exception) { JSONArray() }
        val item = JSONObject().apply {
            put("id", System.currentTimeMillis().toString())
            put("uri", mediaUri.toString())
            put("type", mediaType)
            put("mode", mode)
            put("caption", caption)
            put("sticker", sticker)
            put("filter", filterName)
            put("music", musicUri?.toString() ?: "")
            put("savedAt", System.currentTimeMillis())
        }
        all.put(item)
        prefs.edit().putString(KEY_DRAFTS, all.toString()).apply()
    }

    private fun showDrafts() {
        val all = try { JSONArray(prefs.getString(KEY_DRAFTS, "[]")) } catch (_: Exception) { JSONArray() }
        if (all.length() == 0) {
            Toast.makeText(this, "No saved drafts", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = ArrayList<String>()
        for (i in 0 until all.length()) {
            val item = all.getJSONObject(i)
            labels.add("${item.optString("mode").uppercase()} · ${item.optString("caption").ifBlank { "Untitled draft" }}")
        }
        AlertDialog.Builder(this).setTitle("Your drafts").setItems(labels.toTypedArray()) { _, index ->
            val item = all.getJSONObject(index)
            val path = item.optString("uri")
            if (path.startsWith("file:") && !File(path.toUri().path ?: "").exists()) {
                Toast.makeText(this, "Draft media is no longer available", Toast.LENGTH_SHORT).show()
            } else {
                mediaUri = path.toUri()
                mediaType = item.optString("type", "I")
                mode = item.optString("mode", "post")
                caption = item.optString("caption")
                sticker = item.optString("sticker")
                filterName = item.optString("filter", "Original")
                musicUri = item.optString("music").takeIf { it.isNotBlank() }?.toUri()
                musicLabel.text = if (musicUri == null) "♫ Add music" else "♫ Audio attached"
                showPreview()
            }
        }.setNeutralButton("Delete all") { _, _ -> prefs.edit().remove(KEY_DRAFTS).apply() }.show()
    }

    private fun exportAndContinue(button: Button) {
        if (isExporting) return
        isExporting = true
        button.isEnabled = false
        button.text = "Exporting…"
        Toast.makeText(this, "Applying edits and exporting media", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val outputDir = File(cacheDir, "creator_exports").apply { mkdirs() }
                val output = File(outputDir, "hihlo_${System.currentTimeMillis()}.mp4")
                if (mediaType != "V") {
                    val bitmap = Bitmap.createBitmap(
                        previewFrame.width.coerceAtLeast(1),
                        previewFrame.height.coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888
                    )
                    runOnUiThread {
                        val canvas = Canvas(bitmap)
                        previewFrame.draw(canvas)
                        Thread {
                            try {
                                val jpg = File(outputDir, "hihlo_${System.currentTimeMillis()}.jpg")
                                FileOutputStream(jpg).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it) }
                                bitmap.recycle()
                                runOnUiThread { completeExport(jpg, button) }
                            } catch (error: Exception) {
                                bitmap.recycle()
                                runOnUiThread { exportFailed(error, button) }
                            }
                        }.start()
                    }
                    return@Thread
                }

                val overlayBitmap = Bitmap.createBitmap(
                    previewFrame.width.coerceAtLeast(1),
                    previewFrame.height.coerceAtLeast(1),
                    Bitmap.Config.ARGB_8888
                )
                runOnUiThread {
                    val canvas = Canvas(overlayBitmap)
                    filterOverlay?.draw(canvas)
                    drawingLayer.draw(canvas)
                    overlay.draw(canvas)
                    Thread {
                        try {
                            val overlayEffect = OverlayEffect(
                                listOf(BitmapOverlay.createStaticBitmapOverlay(overlayBitmap))
                            )
                            val editedVideo = EditedMediaItem.Builder(MediaItem.fromUri(mediaUri))
                                .setEffects(Effects(emptyList(), listOf(overlayEffect)))
                                .build()
                            val videoSequence = EditedMediaItemSequence.Builder(listOf(editedVideo)).build()
                            val compositionBuilder = Composition.Builder(videoSequence)
                            musicUri?.let { audioUri ->
                                val musicItem = EditedMediaItem.Builder(MediaItem.fromUri(audioUri))
                                    .setRemoveVideo(true)
                                    .build()
                                val musicSequence = EditedMediaItemSequence.Builder(listOf(musicItem)).build()
                                compositionBuilder.addSequence(musicSequence)
                            }
                            val composition = compositionBuilder.build()
                            val exportTransformer = Transformer.Builder(this)
                                .addListener(object : Transformer.Listener {
                                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                        overlayBitmap.recycle()
                                        runOnUiThread { completeExport(output, button) }
                                    }
                                    override fun onError(
                                        composition: Composition,
                                        exportResult: ExportResult,
                                        exportException: ExportException
                                    ) {
                                        overlayBitmap.recycle()
                                        runOnUiThread { exportFailed(exportException, button) }
                                    }
                                })
                                .build()
                            transformer = exportTransformer
                            exportTransformer.start(composition, output.absolutePath)
                        } catch (error: Exception) {
                            overlayBitmap.recycle()
                            runOnUiThread { exportFailed(error, button) }
                        }
                    }.start()
                }
            } catch (error: Exception) {
                runOnUiThread { exportFailed(error, button) }
            }
        }.start()
    }

    private fun completeExport(file: File, button: Button) {
        isExporting = false
        val exportedUri = Uri.fromFile(file)
        setResult(Activity.RESULT_OK, Intent().apply {
            putExtra(EXTRA_URI, exportedUri.toString())
            putExtra(EXTRA_TYPE, if (file.extension.equals("mp4", true)) "V" else "I")
            putExtra(EXTRA_MODE, mode)
            putExtra(EXTRA_CAPTION, caption)
            putExtra(EXTRA_STICKER, sticker)
            putExtra(EXTRA_FILTER, filterName)
            putExtra(EXTRA_MUSIC, musicUri?.toString().orEmpty())
        })
        Toast.makeText(this, "Media exported successfully", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun exportFailed(error: Throwable, button: Button) {
        isExporting = false
        button.isEnabled = true
        button.text = "Export & Continue"
        Toast.makeText(this, "Export failed: ${error.localizedMessage ?: "Please try again"}", Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        player?.release()
        musicPlayer?.release()
        transformer?.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URI = "creator_media_uri"
        const val EXTRA_TYPE = "creator_media_type"
        const val EXTRA_MODE = "creator_mode"
        const val EXTRA_CAPTION = "creator_caption"
        const val EXTRA_STICKER = "creator_sticker"
        const val EXTRA_FILTER = "creator_filter"
        const val EXTRA_MUSIC = "creator_music"
        const val EXTRA_AUTO_DRAFTS = "creator_auto_drafts"
        private const val KEY_DRAFTS = "saved_drafts"
    }
}
