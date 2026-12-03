package com.app.hihlo.imageVideoConverter

import android.content.Intent
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.app.hihlo.R
import com.app.hihlo.ui.test.ui.applyVerifyFlowSystemBarInsets

class ImageVideoConverter1 : AppCompatActivity() {

    private lateinit var playerView: PlayerView
    private lateinit var videoTrimmerView: VideoTrimmerView
    private lateinit var tvTime: android.widget.TextView
    private lateinit var btnPlayPause: ImageView
    private lateinit var btnMuteUnmute: ImageView
    private lateinit var btnNextVideo: View
    private lateinit var ivBack: ImageView

    private var player: ExoPlayer? = null

    private var originalVideoUri: Uri? = null
    private var originalVideoDurationMs = 0L

    private var trimStartMs = 0L
    private var trimEndMs = 0L

    private val progressHandler = Handler(Looper.getMainLooper())


    private val progressRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return

            val current = p.currentPosition

            videoTrimmerView.updateProgress(current)

            if (current >= trimEndMs && trimEndMs > trimStartMs) {
                p.seekTo(trimStartMs)
                p.play()
            }

            val startTime = formatTime(current)
            val endTime = formatTime(trimEndMs)

            tvTime.text = "$startTime - $endTime"

            progressHandler.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.image_video_converter1)

        applyVerifyFlowSystemBarInsets(
            findViewById(R.id.imageConverter1)
        )

        Log.d("VIDEO_FLOW", ">>> ImageVideoConverter1 OPENED")

        initViews()
        setupBackPress()

        val uriString = intent.getStringExtra("uri")

        if (uriString.isNullOrEmpty()) {
            Toast.makeText(
                this,
                "Invalid video",
                Toast.LENGTH_SHORT
            ).show()

            finish()
            return
        }

        originalVideoUri = uriString.toUri()

        setupVideo(uriString)
        showTrimUI()
    }

    private fun initViews() {

        playerView = findViewById(R.id.playerView)
        videoTrimmerView = findViewById(R.id.videoTrimmerView)
        tvTime = findViewById(R.id.tvTime)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnMuteUnmute = findViewById(R.id.btnMuteUnmute)
        btnNextVideo = findViewById(R.id.btnNextVideo)
        ivBack = findViewById(R.id.ivBack)

        btnNextVideo.setOnClickListener {
            onTrimNext()
        }

        btnPlayPause.setOnClickListener {
            togglePlayback()
        }

        playerView.setOnClickListener {
            togglePlayback()
        }

        btnMuteUnmute.setOnClickListener {
            player?.let {
                checkVolume(it, btnMuteUnmute)
            }
        }

        ivBack.setOnClickListener {
            finish()
        }
    }

    private fun showTrimUI() {

        videoTrimmerView.visibility = View.VISIBLE
        tvTime.visibility = View.VISIBLE
        btnNextVideo.visibility = View.VISIBLE

        btnPlayPause.visibility = View.GONE
        btnMuteUnmute.visibility = View.VISIBLE

        ivBack.setPadding(
            dpToPx(10),
            dpToPx(10),
            dpToPx(10),
            dpToPx(10)
        )

        ivBack.setImageResource(R.drawable.ic_close)
        ivBack.setBackgroundResource(R.drawable.bg_close_button)
    }

    private fun setupVideo(uri: String) {

        playerView.visibility = View.VISIBLE
        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT

        player = ExoPlayer.Builder(this).build().also { exoPlayer ->

            playerView.player = exoPlayer

            exoPlayer.repeatMode = Player.REPEAT_MODE_OFF

            exoPlayer.setMediaItem(
                MediaItem.fromUri(uri.toUri())
            )

            exoPlayer.prepare()
            exoPlayer.play()

            exoPlayer.addListener(
                object : Player.Listener {

                    override fun onIsPlayingChanged(
                        isPlaying: Boolean
                    ) {
                        runOnUiThread {
                            btnPlayPause.setImageResource(
                                if (isPlaying) {
                                    R.drawable.play_icon
                                } else {
                                    R.drawable.pause_icon
                                }
                            )
                        }
                    }
                }
            )
        }

        originalVideoDurationMs = getVideoDuration(uri)

        trimStartMs = 0L
        trimEndMs = originalVideoDurationMs

        videoTrimmerView.setVideoUri(
            uri.toUri(),
            originalVideoDurationMs
        )

        videoTrimmerView.setOnScrubChangedListener { ms ->

            player?.seekTo(ms)
        }

        videoTrimmerView.setOnTrimChangedListener { start, end ->

            trimStartMs = start
            trimEndMs = end

            player?.pause()
            player?.seekTo(start)

            progressHandler.removeCallbacksAndMessages(null)

            startProgressLoop()
        }

        startProgressLoop()
    }

    private fun startProgressLoop() {

        progressHandler.removeCallbacks(progressRunnable)
        progressHandler.post(progressRunnable)
    }

    private fun togglePlayback() {

        player?.let { p ->

            if (p.isPlaying) {
                p.pause()
            } else {
                p.play()
            }

            showPlayPauseButton()
        }
    }

    private fun showPlayPauseButton() {

        btnPlayPause.visibility = View.VISIBLE

        progressHandler.postDelayed({

            if (!isFinishing && !isDestroyed) {
                btnPlayPause.visibility = View.GONE
            }

        }, 1000)
    }

    private fun checkVolume(
        exoPlayer: ExoPlayer,
        muteVolumeButton: ImageView
    ) {

        val isCurrentlyMuted = exoPlayer.volume == 0f

        if (isCurrentlyMuted) {

            exoPlayer.volume = 1f

            muteVolumeButton.setImageResource(
                R.drawable.volume_mute
            )

        } else {

            exoPlayer.volume = 0f

            muteVolumeButton.setImageResource(
                R.drawable.volume_unmute
            )
        }
    }

    private fun onTrimNext() {
        trimStartMs = videoTrimmerView.getTrimStartMs()
        trimEndMs = videoTrimmerView.getTrimEndMs()

        val sourceUri = originalVideoUri ?: return
        val isActuallyTrimmed = trimStartMs > 0L || trimEndMs < originalVideoDurationMs
        if (!isActuallyTrimmed) {
            trimStartMs = 0L
            trimEndMs = -1L
        }

        // Return only the source URI and immutable trim range. The persistent
        // WorkManager job performs the actual trim after Home is visible.
        returnVideoResult(sourceUri)
    }

    private fun returnVideoResult(uri: Uri) {

        val resultIntent = Intent().apply {

            putExtra(
                "uri",
                uri.toString()
            )

            putExtra(
                "type",
                "video"
            )
            putExtra("trim_start_ms", trimStartMs)
            putExtra("trim_end_ms", trimEndMs)

            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }

        setResult(
            RESULT_OK,
            resultIntent
        )

        finish()
    }

    private fun getVideoDuration(
        uriString: String
    ): Long {

        val retriever =
            MediaMetadataRetriever()

        return try {

            retriever.setDataSource(
                this,
                uriString.toUri()
            )

            val time =
                retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION
                )

            time?.toLong() ?: 5000L

        } catch (e: Exception) {

            Log.e(
                "ImageVideoConverter1",
                "Unable to get duration",
                e
            )

            5000L

        } finally {

            retriever.release()
        }
    }

    private fun formatTime(
        millis: Long
    ): String {

        val totalSeconds =
            (millis / 1000L).coerceAtLeast(0L)

        val minutes =
            totalSeconds / 60

        val seconds =
            totalSeconds % 60

        return String.format(
            "%02d:%02d",
            minutes,
            seconds
        )
    }

    private fun dpToPx(dp: Int): Int {

        return (
                dp *
                        resources.displayMetrics.density
                ).toInt()
    }

    private fun setupBackPress() {

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {

                override fun handleOnBackPressed() {
                    finish()
                }
            }
        )
    }

    override fun onDestroy() {
        progressHandler.removeCallbacksAndMessages(null)

        player?.release()
        player = null

        super.onDestroy()
    }
}