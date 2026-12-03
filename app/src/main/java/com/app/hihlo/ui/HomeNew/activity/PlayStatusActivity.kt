package com.app.hihlo.ui.HomeNew.activity

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.method.ScrollingMovementMethod
import android.text.style.ClickableSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.Toast
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.app.hihlo.R
import com.app.hihlo.databinding.ActivityPlayStatusBinding
import com.app.hihlo.databinding.PopupChatSideOptionsBinding
import com.app.hihlo.ui.signUpToHome.LoginResponse
import com.app.hihlo.model.save_recent_chat.request.SaveRecentChatRequest
import com.app.hihlo.model.story_delete.request.StoryDeleteRequest
import com.app.hihlo.model.story_response.Story
import com.app.hihlo.model.story_response.StoryUser
import com.app.hihlo.model.story_seen.request.StorySeen
import com.app.hihlo.network_call.RetrofitBuilder
import com.app.hihlo.preferences.LOGIN_DATA
import com.app.hihlo.preferences.Preferences
import com.app.hihlo.ui.HomeNew.adapter.PostsAdapter
import com.app.hihlo.ui.HomeNew.adapter.FeedPlayer
import com.app.hihlo.ui.HomeNew.utility.CircleOutlineProvider
import com.app.hihlo.ui.home.activity.HomeActivity
import com.app.hihlo.ui.home.view_model.NewStoryViewModel
import com.app.hihlo.ui.reels.bottom_sheet.BlockFlagBottomSheet
import com.app.hihlo.utils.BlockReportUserDialog
import com.app.hihlo.utils.CommonUtils
import com.app.hihlo.utils.CommonUtils.toPx
import com.app.hihlo.HiHloApplication
import com.app.hihlo.utils.RTVariable
import com.app.hihlo.utils.UserDataManager
import com.app.hihlo.utils.network_utils.Status
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.launch
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.palette.graphics.Palette
import com.app.hihlo.utils.FastBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import androidx.core.net.toUri
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi

class PlayStatusActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayStatusBinding

    private var player: ExoPlayer? = null
    private var currentStoryPlaybackUrl: String? = null
    private var hasTriedAssetUrlFallback = false
    private val storyPlaybackListener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) playNext()
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            retryStoryWithAssetUrlFallback()
        }
    }
    private lateinit var userStoryList: ArrayList<StoryUser>

    private var currentUserIndex = 0
    private var currentStoryIndex = 0

    private var isPaused = false
    private var isSinglePlayMode = false
    private var isDeletingStory = false

    private val handler = Handler(Looper.getMainLooper())
    private val progressHandler = Handler(Looper.getMainLooper())

    private var imageDuration = 10000L
    private var imageRemaining = 5000L
    private var imageStartTime = 0L
    private var isKeyboardVisible = false

    private val viewModel: NewStoryViewModel by viewModels()

    // Swipe down variables
    private var downYRight = 0f
    private var downXRight = 0f
    private var isSwipeDownRight = false
    private var downYLeft = 0f
    private var downXLeft = 0f
    private var isSwipeDownLeft = false

    private var swipeThreshold = 0f
    private var touchSlop = 0
    private var clickThreshold = 0f

    // Hold-to-pause variables
    private var holdRunnable: Runnable? = null
    private var isHolding = false
    private val HOLD_DELAY_MS = 150L
    private val HOLD_MOVE_THRESHOLD_DP = 50f
    private var isHoldPause = false
    private var isDismissing = false
    private var wasMutedBeforeBackground = false
    // Distinguish lifecycle pauses from an explicit user pause.
    private var pausedByLifecycle = false
    private var isUserMuteStory = false

    private val imageRunnable = Runnable { playNext() }
    private val progressRunnable = object : Runnable {
        override fun run() {
            updateVideoProgress()
            progressHandler.postDelayed(this, 50)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        binding = ActivityPlayStatusBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val initialStatusHeight = if (resId > 0) resources.getDimensionPixelSize(resId) else 0
        val lp = binding.view.layoutParams
        if (lp != null && lp.height != initialStatusHeight) {
            lp.height = initialStatusHeight
            binding.view.layoutParams = lp
        }

        RTVariable.IS_STORY_VIEW = true
        RTVariable.IS_STATUS_VIEWER_ACTIVATED = true
        UserDataManager.postCommentIsShow(this@PlayStatusActivity, false)

        // Parse story list
        val json = intent.getStringExtra("story_list") ?: "[]"
        val type = object : TypeToken<ArrayList<StoryUser>>() {}.type
        // Gson can populate Kotlin non-null collection properties with null when
        // an older/malformed API payload omits the field. Normalize before any
        // adapter/viewer code indexes the Story collection.
        val parsedUsers = runCatching {
            Gson().fromJson<ArrayList<StoryUser>?>(json, type)
        }.getOrNull().orEmpty()
        val normalizedUsers = ArrayList(
            parsedUsers.filterNotNull().map { storyUser ->
                val safeStories = storyUser.stories
                    ?.filterNotNull()
                    ?.let { ArrayList(it) }
                    ?: arrayListOf()
                storyUser.copy(stories = safeStories)
            }
        )

        val isSinglePlay = intent.getBooleanExtra("is_play_single", false)
        val targetUserId = intent.getStringExtra("user_id") ?: ""
        isSinglePlayMode = isSinglePlay

        userStoryList = if (isSinglePlay && targetUserId.isNotEmpty()) {
            ArrayList(normalizedUsers.filter { it.user_id.toString() == targetUserId })
        } else {
            normalizedUsers
        }

        if (userStoryList.isEmpty()) {
            // Do not run the custom close animation before the root view has
            // been measured; its width/height are still zero during onCreate.
            super.finish()
            overridePendingTransition(0, 0)
            return
        }

        val requestedIndex = if (isSinglePlayMode) 0 else intent.getIntExtra("play_position", 0)
        val safeRequestedIndex = requestedIndex.coerceIn(userStoryList.indices)
        currentUserIndex = if (userStoryList[safeRequestedIndex].stories.isNotEmpty()) {
            safeRequestedIndex
        } else {
            (safeRequestedIndex until userStoryList.size).firstOrNull {
                userStoryList[it].stories.isNotEmpty()
            } ?: userStoryList.indices.firstOrNull {
                userStoryList[it].stories.isNotEmpty()
            } ?: -1
        }

        if (currentUserIndex < 0) {
            super.finish()
            overridePendingTransition(0, 0)
            return
        }

        swipeThreshold = 120 * resources.displayMetrics.density
        clickThreshold = 10 * resources.displayMetrics.density
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val holdMovePx = HOLD_MOVE_THRESHOLD_DP * resources.displayMetrics.density

        // ====== LEFT / RIGHT touch listeners with hold & swipe ======
        binding.rightClickArea.setOnTouchListener { v, event ->
            handleSideTouch(event, v, isRight = true, holdMovePx)
        }
        binding.leftClickArea.setOnTouchListener { v, event ->
            handleSideTouch(event, v, isRight = false, holdMovePx)
        }

        // Touch listeners
        binding.rightClickArea.setOnTouchListener { v, event ->
            handleSideTouch(event, v, isRight = true, holdMovePx)
        }
        binding.leftClickArea.setOnTouchListener { v, event ->
            handleSideTouch(event, v, isRight = false, holdMovePx)
        }

        binding.rightClickArea.setOnClickListener { playNext() }
        binding.leftClickArea.setOnClickListener { playPrevious() }

        binding.ivMenu.bringToFront()
        binding.ivMenu.setOnClickListener {
            pauseStory()
            openSideOptionsPopup(binding.ivMenu)
        }

        binding.sendEditText.setOnClickListener { pauseStory() }
        binding.sendEditText.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) pauseStory() }

        binding.sendButton.setOnClickListener {
            val message = binding.sendEditText.text.toString()
            if (message.isEmpty()) {
                Toast.makeText(this, "Please enter something!", Toast.LENGTH_SHORT).show()
            } else {
                sendMessage(getCurrentStory(), message)
                binding.sendEditText.setText("")
                if (!isKeyboardVisible) resumeStory()
            }
        }

        binding.deleteButton.setOnClickListener {
            if (isDeletingStory) return@setOnClickListener
            // Capture the Story now: the viewer can move on before the dialog is answered.
            val storyToDelete = getCurrentStory()
            val storyOwnerId = getCurrentUser().user_id
            pauseStory()
            CommonUtils.showCustomDialogWithBinding(
                this, "Delete Story",
                onYes = { getDelete(storyToDelete.id, storyOwnerId) },
                onNo = { resumeStory() }
            )
        }

        binding.cvUserPic.setOnClickListener { getClick(0) }
        binding.blurBackground.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                updateKeyboardVisibility(false)
                resumeStory()
            }
            true
        }
        binding.btnMuteUnmute.setOnClickListener {
            if (isUserMuteStory) {
                isUserMuteStory = false
                player?.volume = 1f
                wasMutedBeforeBackground = false
                binding.btnMuteUnmute.setImageResource(R.drawable.volume_mute)
            } else {
                isUserMuteStory = true
                player?.volume = 0f
                wasMutedBeforeBackground = true
                binding.btnMuteUnmute.setImageResource(R.drawable.volume_unmute)
            }
        }

        setupSwipeToDismiss()
        playCurrentStory()
        setObserver()

        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBarHeight = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            val lp = binding.view.layoutParams
            if (lp.height != statusBarHeight) {
                lp.height = statusBarHeight
                binding.view.layoutParams = lp
            }
            val imeHeight = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val navHeight = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            val bottomMargin = if (navHeight > 0) navHeight + dpToPx(8) else dpToPx(48)
            val bottomLp = binding.bottomLayout.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
            if (bottomLp != null && bottomLp.bottomMargin != bottomMargin) {
                bottomLp.bottomMargin = bottomMargin
                binding.bottomLayout.layoutParams = bottomLp
            }
            val keyboardVisible = imeHeight > navHeight
            if (keyboardVisible) {
                isKeyboardVisible = true
                pauseStory()
                binding.bottomLayout.translationY = -(imeHeight - navHeight).toFloat()
            } else {
                isKeyboardVisible = false
                resumeStory()
                binding.bottomLayout.translationY = 0f
            }
            insets
        }
    }

    private fun getCurrentUser() = userStoryList[currentUserIndex]
    private fun getCurrentStory() = getCurrentUser().stories[currentStoryIndex]

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSwipeToDismiss() {
        var downY = 0f
        var downX = 0f
        var isSwipingUp = false
        binding.root.setOnTouchListener { _, event ->
            if (isKeyboardVisible || isDismissing) return@setOnTouchListener false

            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    downX = event.rawX
                    isDismissing = false
                    isSwipingUp = false
                    startHoldTimer()
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val diff = event.rawY - downY
                    val diffX = kotlin.math.abs(event.rawX - downX)

                    if (diff < -40 * resources.displayMetrics.density && diffX < kotlin.math.abs(diff) * 1.5f) {
                        isSwipingUp = true
                        cancelHold()
                    }

                    if (kotlin.math.abs(diff) > 20) {
                        cancelHold()
                        if (isHolding) {
                            isHolding = false
                            resumeStory()
                            isHoldPause = false
                        }
                    }
                    if (diff > 0 && !isHolding && !isSwipingUp) {
                        binding.root.translationY = diff
                        val progress = (diff / binding.root.height).coerceIn(0f, 1f)
                        binding.root.scaleX = 1f - (progress * 0.15f)
                        binding.root.scaleY = 1f - (progress * 0.15f)
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    cancelHold()
                    val diff = event.rawY - downY
                    val diffX = kotlin.math.abs(event.rawX - downX)

                    if (isSwipingUp || (diff < -40 * resources.displayMetrics.density && diffX < kotlin.math.abs(diff) * 1.5f)) {
                        isHolding = false
                        isHoldPause = false
                        openCommentBoxWithKeyboard()
                        return@setOnTouchListener true
                    }

                    if (isHolding) {
                        isHolding = false
                        resumeStory()
                        isHoldPause = false
                        return@setOnTouchListener true
                    }

                    if (diff > 250) {
                        isDismissing = true
                        binding.root.animate()
                            .translationY(binding.root.height.toFloat())
                            .scaleX(0.9f)
                            .scaleY(0.9f)
                            .setDuration(180)
                            .withEndAction { finish() }
                            .start()
                    } else {
                        binding.root.animate()
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(150)
                            .start()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun setupProgressBars() {
        val container = binding.storyProgressContainer
        container.removeAllViews()
        container.isVisible = true

        val count = getCurrentUser().stories.size

        for (i in 0 until count) {
            // Create a FrameLayout to hold track + progress fill
            val progressWrapper = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dpToPx(3), 1f).apply {
                    marginStart = if (i == 0) 0 else dpToPx(2)
                    marginEnd = if (i == count - 1) 0 else dpToPx(2)
                }
            }

            // Track (background)
            val track = View(this).apply {
                setBackgroundColor(Color.parseColor("#808080"))
            }

            progressWrapper.addView(
                track,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )

            // Progress fill (foreground)
            val fill = View(this).apply {
                setBackgroundColor(Color.WHITE)
            }
            val fillParams = FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT)
            fillParams.gravity = Gravity.START
            progressWrapper.addView(fill, fillParams)

            // Store the fill view for later progress updates
            progressWrapper.tag = fill   // we'll use tag to retrieve it

            container.addView(progressWrapper)

            // Set initial progress for already watched stories
            if (i < currentStoryIndex) {
                (fill.layoutParams as FrameLayout.LayoutParams).width =
                    ViewGroup.LayoutParams.MATCH_PARENT
                fill.requestLayout()
            }
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    @OptIn(UnstableApi::class)
    private fun playCurrentStory() {
        if (currentUserIndex !in userStoryList.indices) {
            finish()
            return
        }
        val user = getCurrentUser()
        if (currentStoryIndex !in user.stories.indices) {
            moveToNextUser()
            return
        }

        setupProgressBars()
        val story = getCurrentStory()

        // Queue upcoming Stories across the remaining users while this Story plays.
        // The shared disk cache is reused by the Story ExoPlayer.
        val upcomingStoryVideos = buildList {
            for (userIndex in currentUserIndex until userStoryList.size) {
                val storyUser = userStoryList[userIndex]
                val firstStoryIndex = if (userIndex == currentUserIndex) currentStoryIndex else 0
                storyUser.stories.drop(firstStoryIndex)
                    .filter { !isImageStory(it) }
                    .forEach { item ->
                        add(
                            com.app.hihlo.model.home.response.Post(
                                asset_type = "V",
                                playback_url = item.playback_url?.takeIf { url -> url.isNotBlank() }
                                    ?: item.asset_url
                            )
                        )
                    }
            }
        }
        FeedPlayer.prebufferPage(
            this,
            upcomingStoryVideos,
            pageSize = upcomingStoryVideos.size
        )

        viewModel.hitSeenStoryDataApi(
            "Bearer " + (Preferences.getCustomModelPreference<LoginResponse>(
                this, LOGIN_DATA
            )?.payload?.authToken ?: ""),
            StorySeen(storyId = story.id.toString())
        )

        updateUIForStory(story)
        resetPlayerForNextStory()
        binding.playerView.setKeepContentOnPlayerReset(true)
        handler.removeCallbacks(imageRunnable)
        progressHandler.removeCallbacksAndMessages(null)

        val rawUrl = story.asset_url ?: ""
        val validUrl = normalizeStoryMediaUrl(rawUrl)
        currentStoryPlaybackUrl = null
        hasTriedAssetUrlFallback = false

        if (isImageStory(story)) {
            binding.storyBackground.visibility = View.VISIBLE
            binding.storyImage.visibility = View.VISIBLE
            binding.playerView.visibility = View.GONE

            Glide.with(this)
                .asBitmap()
                .load(validUrl)
                .into(object : CustomTarget<Bitmap>() {
                    override fun onResourceReady(
                        resource: Bitmap,
                        transition: Transition<in Bitmap>?,
                    ) {
                        val softwareBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            && resource.config == Bitmap.Config.HARDWARE) {
                            resource.copy(Bitmap.Config.ARGB_8888, false)
                        } else resource

                        // Preserve the exact media framing chosen when the Status was created.
                        // Do not auto-crop black borders or zoom into the uploaded image.
                        binding.storyImage.adjustViewBounds = false
                        binding.storyImage.scaleType = ImageView.ScaleType.FIT_CENTER
                        binding.storyImage.setImageBitmap(softwareBitmap)

                        // Keep the surrounding story background consistent with the original media.
                        applyColorGradientBackground(softwareBitmap)
                    }

                    override fun onLoadCleared(placeholder: Drawable?) {}

                    override fun onLoadFailed(errorDrawable: Drawable?) {
                        super.onLoadFailed(errorDrawable)
                    }
                })

            imageRemaining = imageDuration
            startImageProgress()
        } else {
            binding.storyBackground.visibility = View.VISIBLE
            binding.storyImage.visibility = View.GONE
            binding.playerView.visibility = View.VISIBLE
            // Prefer the server playback URL, but fall back to the original asset URL.
            val playbackRawUrl = sequenceOf(story.playback_url, story.asset_url)
                .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
                .firstOrNull()
                ?: run {
                    android.util.Log.e("StoryViewer", "Video story ${story.id} has no playable URL")
                    playNext()
                    return
                }
            val playbackUrl = normalizeStoryMediaUrl(playbackRawUrl)
            currentStoryPlaybackUrl = playbackUrl
            hasTriedAssetUrlFallback = story.asset_url
                ?.takeIf { it.isNotBlank() }
                ?.let(::normalizeStoryMediaUrl) == playbackUrl || story.asset_url.isNullOrBlank()
            // Reuse the same ExoPlayer slot that the pagination prefetch queue warmed.
            player = com.app.hihlo.ui.HomeNew.adapter.FeedPlayer.acquire(this, playbackUrl, 0L)
            player?.repeatMode = Player.REPEAT_MODE_OFF
            if (binding.playerView.player !== player) binding.playerView.player = player
            binding.playerView.setKeepContentOnPlayerReset(true)
            binding.playerView.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM

            player?.removeListener(storyPlaybackListener)
            player?.addListener(storyPlaybackListener)
            // acquire() has already prepared the prefetched source or started it
            // through the shared cache when this Story was not prefetched in time.

            // Set solid black background for videos (no gradient)
            binding.storyBackground.setBackgroundColor(Color.BLACK)
            binding.root.setBackgroundColor(Color.BLACK)
            window.setBackgroundDrawable(ColorDrawable(Color.BLACK))

            if (isUserMuteStory) {
                player?.volume = 0f
                wasMutedBeforeBackground = true
                binding.btnMuteUnmute.setImageResource(R.drawable.volume_unmute)
            } else {
                player?.volume = 1f
                wasMutedBeforeBackground = false
                binding.btnMuteUnmute.setImageResource(R.drawable.volume_mute)
            }

            player?.play()
            startVideoProgress()
        }
    }

    private fun isImageStory(story: Story): Boolean =
        story.asset_type.equals("I", ignoreCase = true) ||
            story.asset_type.equals("image", ignoreCase = true)

    private fun normalizeStoryMediaUrl(rawUrl: String): String {
        val value = rawUrl.trim()
        return if (value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)) {
            value
        } else {
            "https://$value"
        }
    }

    private fun retryStoryWithAssetUrlFallback() {
        val story = runCatching { getCurrentStory() }.getOrNull() ?: return
        val fallbackUrl = story.asset_url?.trim()?.takeIf { it.isNotEmpty() }
            ?.let(::normalizeStoryMediaUrl)
        if (hasTriedAssetUrlFallback || fallbackUrl == null ||
            fallbackUrl == currentStoryPlaybackUrl) {
            android.util.Log.e("StoryViewer", "Video playback failed for story ${story.id}")
            playNext()
            return
        }

        hasTriedAssetUrlFallback = true
        currentStoryPlaybackUrl = fallbackUrl
        android.util.Log.w("StoryViewer", "Retrying story ${story.id} with asset_url fallback")
        runCatching {
            val previousPlayer = player
            previousPlayer?.removeListener(storyPlaybackListener)
            previousPlayer?.pause()
            val fallbackPlayer =
                com.app.hihlo.ui.HomeNew.adapter.FeedPlayer.acquire(this, fallbackUrl, 0L)
            player = fallbackPlayer
            fallbackPlayer.repeatMode = Player.REPEAT_MODE_OFF
            fallbackPlayer.removeListener(storyPlaybackListener)
            fallbackPlayer.addListener(storyPlaybackListener)
            binding.playerView.player = fallbackPlayer
            fallbackPlayer.volume = if (isUserMuteStory) 0f else 1f
            fallbackPlayer.play()
            progressHandler.removeCallbacksAndMessages(null)
            startVideoProgress()
        }.onFailure { error ->
            android.util.Log.e("StoryViewer", "Asset URL fallback failed for story ${story.id}", error)
            playNext()
        }
    }

    private fun updateUIForStory(story: Story) {
        val user = getCurrentUser()
        binding.tvUserName.text = user.userDetail.name
        val location = "${user.userDetail.city ?: ""}, ${user.userDetail.country ?: "India"}"
        binding.tvUserLocation.text = location
        Glide.with(this).load(user.userDetail.profile_image)
            .placeholder(R.drawable.profile_placeholder).into(binding.ivUserPic)

        if (user.userDetail.is_creator == 2 || user.userDetail.is_verified == 1) {
            binding.ivVerifiedNameTick.visibility = View.VISIBLE
        } else {
            binding.ivVerifiedNameTick.visibility = View.GONE
        }

        val time = CommonUtils.getTimeAgo(story.created_at)
        binding.tvStatusTime.text = time
        binding.btnMuteUnmute.isVisible = !isImageStory(story)

        val loginUserId = Preferences.getCustomModelPreference<LoginResponse>(
            this, LOGIN_DATA
        )?.payload?.userId
        val isMyStory = loginUserId != null && loginUserId == user.user_id

        if (isMyStory) {
            binding.seenLayout.visibility = View.VISIBLE
            binding.seenCount.text = (story.seen_count ?: 0).toString()
            binding.deleteButton.visibility = View.VISIBLE
            binding.sendButton.visibility = View.GONE
            binding.sendEditText.visibility = View.GONE
            binding.ivMenu.visibility = View.GONE
        } else {
            binding.seenLayout.visibility = View.GONE
            binding.deleteButton.visibility = View.GONE
            binding.sendButton.visibility = View.VISIBLE
            binding.sendEditText.visibility = View.VISIBLE
            binding.ivMenu.visibility = View.VISIBLE
        }
        setupCaption(story.caption)
    }

    private fun cropLetterboxBorders(bitmap: Bitmap): Bitmap {
        return try {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 20 || h <= 20) return bitmap

            var top = 0
            var bottom = h - 1
            var left = 0
            var right = w - 1

            val sampleStepX = (w / 40).coerceAtLeast(1)
            val sampleStepY = (h / 40).coerceAtLeast(1)

            // Scan top rows for black letterbox (up to 45% of height)
            for (y in 0 until (h * 0.45).toInt()) {
                var totalBrightness = 0L
                var count = 0
                for (x in 0 until w step sampleStepX) {
                    val pixel = bitmap.getPixel(x, y)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    totalBrightness += (r + g + b) / 3
                    count++
                }
                val avgBrightness = if (count > 0) totalBrightness / count else 0
                if (avgBrightness > 28) {
                    top = y
                    break
                }
            }

            // Scan bottom rows for black letterbox (from bottom up to 55% of height)
            for (y in (h - 1) downTo (h * 0.55).toInt()) {
                var totalBrightness = 0L
                var count = 0
                for (x in 0 until w step sampleStepX) {
                    val pixel = bitmap.getPixel(x, y)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    totalBrightness += (r + g + b) / 3
                    count++
                }
                val avgBrightness = if (count > 0) totalBrightness / count else 0
                if (avgBrightness > 28) {
                    bottom = y
                    break
                }
            }

            // Scan left columns for black pillarbox (up to 30% of width)
            for (x in 0 until (w * 0.30).toInt()) {
                var totalBrightness = 0L
                var count = 0
                for (y in top..bottom step sampleStepY) {
                    val pixel = bitmap.getPixel(x, y)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    totalBrightness += (r + g + b) / 3
                    count++
                }
                val avgBrightness = if (count > 0) totalBrightness / count else 0
                if (avgBrightness > 28) {
                    left = x
                    break
                }
            }

            // Scan right columns for black pillarbox (from right down to 70% of width)
            for (x in (w - 1) downTo (w * 0.70).toInt()) {
                var totalBrightness = 0L
                var count = 0
                for (y in top..bottom step sampleStepY) {
                    val pixel = bitmap.getPixel(x, y)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    totalBrightness += (r + g + b) / 3
                    count++
                }
                val avgBrightness = if (count > 0) totalBrightness / count else 0
                if (avgBrightness > 28) {
                    right = x
                    break
                }
            }

            val croppedWidth = right - left + 1
            val croppedHeight = bottom - top + 1

            if (croppedWidth > 30 && croppedHeight > 30 &&
                (top > 5 || bottom < h - 6 || left > 5 || right < w - 6)) {
                Bitmap.createBitmap(bitmap, left, top, croppedWidth, croppedHeight)
            } else {
                bitmap
            }
        } catch (e: Exception) {
            bitmap
        }
    }

    private fun extractEdgeColorGradient(bitmap: Bitmap): GradientDrawable {
        return try {
            val palette = try { Palette.from(bitmap).generate() } catch (e: Exception) { null }
            val defaultTop = palette?.getVibrantColor(0)
                ?: palette?.getLightVibrantColor(0)
                ?: palette?.getDominantColor(0xFF334155.toInt())
                ?: 0xFF334155.toInt()

            val defaultBtm = palette?.getDarkVibrantColor(0)
                ?: palette?.getMutedColor(0)
                ?: palette?.getDarkMutedColor(0xFF1E293B.toInt())
                ?: 0xFF1E293B.toInt()

            val sampleW = 60
            val sampleH = 60
            val scaled = Bitmap.createScaledBitmap(bitmap, sampleW, sampleH, true)

            // Extract TOP region color - search in top 40% for non-black pixels
            var topR = 0L
            var topG = 0L
            var topB = 0L
            var topCount = 0

            val topLimit = (sampleH * 0.40).toInt().coerceIn(1, sampleH / 2)
            for (y in 0 until topLimit) {
                for (x in 0 until sampleW) {
                    val pixel = scaled.getPixel(x, y)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    val brightness = (r + g + b) / 3
                    val alpha = Color.alpha(pixel)
                    if (alpha > 40 && brightness > 40) {
                        topR += r
                        topG += g
                        topB += b
                        topCount++
                    }
                }
            }

            // Extract BOTTOM region color - search in bottom 40% for non-black pixels
            var btmR = 0L
            var btmG = 0L
            var btmB = 0L
            var btmCount = 0

            val btmStart = (sampleH * 0.60).toInt().coerceIn(sampleH / 2, sampleH - 1)
            for (y in btmStart until sampleH) {
                for (x in 0 until sampleW) {
                    val pixel = scaled.getPixel(x, y)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    val brightness = (r + g + b) / 3
                    val alpha = Color.alpha(pixel)
                    if (alpha > 40 && brightness > 40) {
                        btmR += r
                        btmG += g
                        btmB += b
                        btmCount++
                    }
                }
            }

            val topColor = if (topCount > 10) {
                Color.rgb((topR / topCount).toInt().coerceIn(0, 255), (topG / topCount).toInt().coerceIn(0, 255), (topB / topCount).toInt().coerceIn(0, 255))
            } else {
                if (defaultTop != 0) defaultTop else 0xFF334155.toInt()
            }

            val btmColor = if (btmCount > 10) {
                Color.rgb((btmR / btmCount).toInt().coerceIn(0, 255), (btmG / btmCount).toInt().coerceIn(0, 255), (btmB / btmCount).toInt().coerceIn(0, 255))
            } else {
                if (defaultBtm != 0) defaultBtm else 0xFF1E293B.toInt()
            }

            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(topColor, btmColor)
            )
        } catch (e: Exception) {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF334155.toInt(), 0xFF1E293B.toInt())
            )
        }
    }

    private fun applyColorGradientBackground(bitmap: Bitmap) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            binding.storyBackground.setRenderEffect(null)
        }
        val gradient = extractEdgeColorGradient(bitmap)
        binding.storyBackground.background = gradient
        binding.root.background = gradient
        window.setBackgroundDrawable(gradient)
        binding.storyBackground.visibility = View.VISIBLE
    }

    private fun moveToNextUser() {
        currentUserIndex++
        currentStoryIndex = 0
        if (currentUserIndex >= userStoryList.size) finish() else playCurrentStory()
    }

    private fun playNext() {
        currentStoryIndex++
        val user = getCurrentUser()
        if (currentStoryIndex >= user.stories.size) {
            moveToNextUser()
        } else {
            playCurrentStory()
        }
    }

    private fun playPrevious() {
        if (isSinglePlayMode) {
            finish(); return
        }
        if (currentStoryIndex > 0) {
            currentStoryIndex--
        } else if (currentUserIndex > 0) {
            currentUserIndex--
            currentStoryIndex = getCurrentUser().stories.size - 1
        } else {
            finish()
            return
        }
        playCurrentStory()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupCaption(fullText: String?) {
        if (fullText.isNullOrEmpty()) {
            binding.captionCollapsed.text = ""
            binding.captionExpanded.text = ""
            binding.moreLessText.visibility = View.GONE
            binding.captionContainer.setBackgroundColor(Color.TRANSPARENT)
            return
        }

        fun setCaptionBackground(isExpanded: Boolean) {
            if (isExpanded) {
                val cornerRadius = 25f.toPx(this)
                val shapeDrawable = MaterialShapeDrawable(
                    ShapeAppearanceModel.Builder()
                        .setTopLeftCorner(CornerFamily.ROUNDED, cornerRadius)
                        .setTopRightCorner(CornerFamily.ROUNDED, cornerRadius)
                        .build()
                )
                shapeDrawable.fillColor = ColorStateList.valueOf(Color.parseColor("#70000000"))
                binding.captionContainer.background = shapeDrawable
            } else {
                binding.captionContainer.setBackgroundColor(Color.TRANSPARENT)
            }
        }

        binding.captionCollapsed.text = fullText
        binding.captionCollapsed.maxLines = 1
        binding.captionCollapsed.ellipsize = TextUtils.TruncateAt.END
        binding.captionCollapsed.visibility = View.VISIBLE
        binding.captionExpanded.visibility = View.GONE
        binding.moreLessText.visibility = View.GONE
        binding.moreLessText.text = "More"

        setCaptionBackground(false)

        binding.captionCollapsed.post {
            val layout = binding.captionCollapsed.layout
            if (layout != null) {
                val isTruncated = layout.lineCount > 1 ||
                        (layout.lineCount == 1 && layout.getEllipsisCount(0) > 0)
                binding.moreLessText.visibility = if (isTruncated) View.VISIBLE else View.GONE
            }
        }

        binding.moreLessText.setOnClickListener {
            pauseStory()
            setCaptionBackground(true)

            binding.captionCollapsed.visibility = View.GONE
            binding.moreLessText.visibility = View.GONE
            binding.captionExpanded.visibility = View.VISIBLE

            val spannable = SpannableStringBuilder(fullText)
            val lessText = " Less"
            spannable.append(lessText)

            val start = fullText.length
            val end = spannable.length

            val typeface = ResourcesCompat.getFont(this, R.font.manrope_bold)
            typeface?.let {
                spannable.setSpan(
                    PostsAdapter.CustomTypefaceSpan(it),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            val clickableSpan = object : ClickableSpan() {
                override fun onClick(widget: View) {
                    binding.captionExpanded.visibility = View.GONE
                    binding.captionCollapsed.visibility = View.VISIBLE
                    binding.moreLessText.visibility = View.VISIBLE
                    setCaptionBackground(false)
                    resumeStory()
                }

                override fun updateDrawState(ds: TextPaint) {
                    ds.isUnderlineText = false
                    ds.color = getColor(R.color.theme)
                }
            }
            spannable.setSpan(clickableSpan, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

            binding.captionExpanded.text = spannable
            binding.captionExpanded.movementMethod = ScrollingMovementMethod()
            binding.captionExpanded.highlightColor = Color.TRANSPARENT
        }

        // Touch conflict fix
        var isScrolling = false
        var downY = 0f
        binding.captionExpanded.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    isScrolling = false
                    downY = event.rawY
                }

                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(event.rawY - downY) > 20) isScrolling = true
                }

                MotionEvent.ACTION_UP -> {
                    if (!isScrolling) {
                        binding.captionExpanded.visibility = View.GONE
                        binding.captionCollapsed.visibility = View.VISIBLE
                        binding.moreLessText.visibility = View.VISIBLE
                        setCaptionBackground(false)
                        resumeStory()
                    }
                }
            }
            false
        }
    }

    private fun startImageProgress() {
        imageStartTime = System.currentTimeMillis()
        progressHandler.post(object : Runnable {
            override fun run() {
                if (isPaused) return
                val elapsed = System.currentTimeMillis() - imageStartTime
                val progressFraction = (elapsed.toFloat() / imageDuration).coerceAtMost(1f)
                val wrapper =
                    binding.storyProgressContainer.getChildAt(currentStoryIndex) as? FrameLayout
                val fill = wrapper?.tag as? View
                fill?.let {
                    val totalWidth = wrapper.width
                    val fillWidth = (totalWidth * progressFraction).toInt()
                    (it.layoutParams as FrameLayout.LayoutParams).width = fillWidth
                    it.requestLayout()
                }

                if (elapsed < imageDuration) {
                    progressHandler.postDelayed(this, 50)
                } else {
                    playNext()
                }
            }
        })
    }

    private fun startVideoProgress() {
        progressHandler.post(progressRunnable)
    }

    private fun updateVideoProgress() {
        player?.let {
            val dur = it.duration
            val cur = it.currentPosition
            if (dur > 0) {
                val progressFraction = (cur.toFloat() / dur).coerceAtMost(1f)
                val wrapper =
                    binding.storyProgressContainer.getChildAt(currentStoryIndex) as? FrameLayout
                val fill = wrapper?.tag as? View
                fill?.let { fil ->
                    val totalWidth = wrapper.width
                    val fillWidth = (totalWidth * progressFraction).toInt()
                    (fil.layoutParams as FrameLayout.LayoutParams).width = fillWidth
                    fil.requestLayout()
                }
            }
        }
    }

    private fun pauseStory() {
        if (isPaused) return
        isPaused = true
        player?.pause()
        if (isImageStory(getCurrentStory())) {
            val elapsed = System.currentTimeMillis() - imageStartTime
            imageRemaining -= elapsed
            if (imageRemaining < 0) imageRemaining = 0
        }
        handler.removeCallbacks(imageRunnable)
        progressHandler.removeCallbacksAndMessages(null)
        binding.blurBackground.isVisible = !isHoldPause
    }

    private fun resumeStory() {
        if (!isPaused) return
        isPaused = false
        if (isImageStory(getCurrentStory())) {
            startImageProgress()
        } else {
            player?.play()
            startVideoProgress()
        }
        binding.blurBackground.isVisible = false
    }

    /** Pause the previous clip but retain its decoded frame until the next clip renders. */
    private fun resetPlayerForNextStory() {
        player?.removeListener(storyPlaybackListener)
        player?.playWhenReady = false
        player?.pause()
    }

    private fun releasePlayer() {
        binding.playerView.player = null
        // FeedPlayer owns this shared instance; an Activity must not release it.
        player?.removeListener(storyPlaybackListener)
        player?.pause()
        player = null
    }

    private fun handleSideTouch(
        event: MotionEvent,
        v: View,
        isRight: Boolean,
        holdMovePx: Float,
    ): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                if (isRight) {
                    downYRight = event.rawY
                    downXRight = event.rawX
                    isSwipeDownRight = false
                } else {
                    downYLeft = event.rawY
                    downXLeft = event.rawX
                    isSwipeDownLeft = false
                }
                startHoldTimer()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val downX = if (isRight) downXRight else downXLeft
                val downY = if (isRight) downYRight else downYLeft
                val diffY = event.rawY - downY
                val diffX = kotlin.math.abs(event.rawX - downX)

                if (diffY < -40 * resources.displayMetrics.density && diffX < kotlin.math.abs(diffY) * 1.5f) {
                    // Swiping UP
                    cancelHold()
                }

                if (kotlin.math.abs(diffY) > holdMovePx || diffX > holdMovePx) {
                    cancelHold()
                    if (isPaused && isHoldPause) {
                        resumeStory()
                        isHoldPause = false
                    }
                }

                if (diffY > swipeThreshold && diffX < holdMovePx * 3) {
                    if (isRight) isSwipeDownRight = true else isSwipeDownLeft = true
                }
                if ((isRight && isSwipeDownRight) || (!isRight && isSwipeDownLeft)) {
                    handleSwipeDownAnimation(event, downY)
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelHold()
                val downX = if (isRight) downXRight else downXLeft
                val downY = if (isRight) downYRight else downYLeft
                val diffY = event.rawY - downY
                val diffX = kotlin.math.abs(event.rawX - downX)
                val totalMoveX = diffX
                val totalMoveY = kotlin.math.abs(diffY)

                if (diffY < -40 * resources.displayMetrics.density && diffX < kotlin.math.abs(diffY) * 1.5f) {
                    // Swipe up detected - open comment box with keyboard
                    isHolding = false
                    isHoldPause = false
                    openCommentBoxWithKeyboard()
                    return true
                }

                if ((isRight && isSwipeDownRight) || (!isRight && isSwipeDownLeft)) {
                    handleSwipeDownAnimation(event, downY)
                } else if (totalMoveX < touchSlop && totalMoveY < touchSlop) {
                    if (!isHolding) {
                        v.performClick()
                    } else {
                        isHolding = false
                        resumeStory()
                        isHoldPause = false
                    }
                } else if (isHolding) {
                    isHolding = false
                    resumeStory()
                    isHoldPause = false
                }
                return true
            }

            else -> return false
        }
    }

    private fun openCommentBoxWithKeyboard() {
        if (isDismissing) return
        if (binding.sendEditText.visibility != View.VISIBLE) return
        pauseStory()
        binding.sendEditText.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(binding.sendEditText, InputMethodManager.SHOW_IMPLICIT)
        binding.sendEditText.postDelayed({
            val imm2 = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm2?.showSoftInput(binding.sendEditText, InputMethodManager.SHOW_IMPLICIT)
        }, 100)
    }

    private fun handleSwipeDownAnimation(event: MotionEvent, startY: Float): Boolean {
        when (event.action) {
            MotionEvent.ACTION_MOVE -> {
                val diff = event.rawY - startY
                if (diff > 0) binding.root.translationY = diff
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val diff = event.rawY - startY

                if (diff > 250) {
                    // Smoothly continue animation downward before closing
                    binding.root.animate()
                        .translationY(binding.root.height.toFloat())
                        .setDuration(180)
                        .withEndAction {
                            // Reset translation before finish so animation works correctly
                            binding.root.translationY = 0f
                            finish()
                        }
                        .start()
                } else {
                    binding.root.animate()
                        .translationY(0f)
                        .setDuration(150)
                        .start()
                }
                return true
            }

            else -> return false
        }
    }

    private fun startHoldTimer() {
        holdRunnable?.let { handler.removeCallbacks(it) }
        isHolding = false
        val action = Runnable {
            if (!isPaused) {
                isHoldPause = true
                isHolding = true
                pauseStory()
            }
        }
        holdRunnable = action
        handler.postDelayed(action, HOLD_DELAY_MS)
    }

    private fun cancelHold() {
        holdRunnable?.let { handler.removeCallbacks(it) }
    }

    private fun updateKeyboardVisibility(visible: Boolean) {
        if (isKeyboardVisible == visible) return
        isKeyboardVisible = visible
        if (visible) pauseStory()
        else {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(currentFocus?.windowToken, 0)
            binding.blurBackground.isVisible = false
            resumeStory()
        }
    }

    fun getClick(click: Int) {
        if (click == 0 && currentUserIndex in userStoryList.indices) {
            val userId = userStoryList[currentUserIndex].user_id.toString()
            HiHloApplication.isStackMode = true
            RTVariable.IS_STATUS_PROFILE_CLICKED = true
            val intent = Intent(this, HomeActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                putExtra("navigate_to_profile", true)
                putExtra("profile_user_id", userId)
                putExtra("profile_from", "secondStory")
            }
            startActivity(intent)
        }
    }

    private fun getDelete(storyId: Int, ownerUserId: Int) {
        // Ignore a second tap while the first delete request is still running.
        if (isDeletingStory) return
        isDeletingStory = true
        binding.deleteButton.isEnabled = false
        lifecycleScope.launch {
            val response = try {
                val token = "Bearer " + Preferences.getCustomModelPreference<LoginResponse>(
                    this@PlayStatusActivity, LOGIN_DATA
                )?.payload?.authToken
                RetrofitBuilder.apiService.deleteStory(
                    token,
                    StoryDeleteRequest(storyId = storyId.toString())
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("StoryViewer", "delete-story failed for story $storyId", e)
                null
            }
            isDeletingStory = false
            binding.deleteButton.isEnabled = true

            if (response == null) {
                // The request never reached the server or its reply could not be read.
                // This used to fail silently, so the Story simply stayed on screen.
                Toast.makeText(
                    this@PlayStatusActivity,
                    "Couldn't delete the story. Please check your connection and try again.",
                    Toast.LENGTH_SHORT
                ).show()
                resumeStory()
                return@launch
            }
            if (response.status != 1) {
                val serverMessage: String? = response.message
                android.util.Log.e(
                    "StoryViewer",
                    "delete-story rejected for story $storyId: status=${response.status} code=${response.code} message=$serverMessage"
                )
                Toast.makeText(
                    this@PlayStatusActivity,
                    serverMessage?.takeIf { it.isNotBlank() } ?: "Couldn't delete the story.",
                    Toast.LENGTH_SHORT
                ).show()
                resumeStory()
                return@launch
            }
            onStoryDeleted(storyId, ownerUserId)
        }
    }

    /** Removes the deleted Story everywhere the app holds it and moves the viewer on. */
    private fun onStoryDeleted(storyId: Int, ownerUserId: Int) {
        // Home reloads its stories row when it sees this flag.
        RTVariable.IS_STATUS_DELETED = true
        // Update the shared stories list now, so a viewer opened before Home finishes its
        // reload (for example from Reels) does not show the deleted Story again.
        RTVariable.statusListGlobal = RTVariable.statusListGlobal.map { storyUser ->
            if (storyUser.user_id != ownerUserId) {
                storyUser
            } else {
                val stories: List<Story>? = storyUser.stories
                val remaining = ArrayList(stories.orEmpty().filter { it.id != storyId })
                storyUser.copy(stories = remaining, isStoriesUploaded = remaining.isNotEmpty())
            }
        }
        Toast.makeText(this, "Story deleted", Toast.LENGTH_SHORT).show()

        val userIndex = userStoryList.indexOfFirst { it.user_id == ownerUserId }
        if (userIndex < 0) {
            finish()
            return
        }
        val owner = userStoryList[userIndex]
        val deletedIndex = owner.stories.indexOfFirst { it.id == storyId }
        if (deletedIndex >= 0) owner.stories.removeAt(deletedIndex)

        // The delete dialog paused the viewer. Clear that state so the next Story's
        // timer and video actually run (they stop at once while isPaused is true).
        isPaused = false
        isHoldPause = false
        binding.blurBackground.isVisible = false

        if (owner.stories.isEmpty()) {
            userStoryList.removeAt(userIndex)
            if (isSinglePlayMode || userStoryList.isEmpty()) {
                finish()
                return
            }
            // Like Instagram, continue with the next person's stories.
            currentUserIndex = userIndex
            currentStoryIndex = 0
        } else if (userIndex == currentUserIndex && deletedIndex in 0 until currentStoryIndex) {
            currentStoryIndex--
        }
        // playCurrentStory() moves to the next user, or closes the viewer, when the
        // index is past the end of the list.
        playCurrentStory()
    }

    private fun openSideOptionsPopup(view: View) {
        pauseStory()
        val currentUserId = getCurrentUser().user_id.toString()
        BlockReportUserDialog.show(
            context = this,
            anchorView = view,
            onBlock = {
                BlockFlagBottomSheet().apply {
                    arguments = Bundle().apply {
                        putString("screen", "block")
                        putString("userId", currentUserId)
                    }
                }.show(supportFragmentManager, "BlockBottomSheet")
            },
            onReport = {
                BlockFlagBottomSheet().apply {
                    arguments = Bundle().apply {
                        putString("screen", "flag")
                        putString("userId", currentUserId)
                    }
                }.show(supportFragmentManager, "FlagBottomSheet")
            },
            onCancel = {
                resumeStory()
            }
        )
    }

    private fun sendMessage(other: Story, message: String) {
        viewModel.hitSaveRecentChatDataApi(
            "Bearer " + Preferences.getCustomModelPreference<LoginResponse>(
                this,
                LOGIN_DATA
            )?.payload?.authToken,
            SaveRecentChatRequest(toUserId = getCurrentUser().user_id.toString(), message = message)
        )
    }

    private fun setObserver() {
        viewModel.seenStoryLiveData().observe(this) { res ->
            when (res.status) {
                Status.SUCCESS -> {
                    //ProcessDialog.dismissDialog(true)
                }

                Status.LOADING -> {
                    //ProcessDialog.showDialog(this, true)
                }

                Status.ERROR -> {
                    //Log.e("TAG", "Error: ${res.message}")
                    //ProcessDialog.dismissDialog(true)
                }
            }
        }
    }

    override fun onPause() {
        // Stop playback and timers while the Activity is not visible.
        // Guard the empty-story launch path before pauseStory() reads the current item.
        if (!isPaused && ::userStoryList.isInitialized &&
            currentUserIndex in userStoryList.indices &&
            currentStoryIndex in userStoryList[currentUserIndex].stories.indices
        ) {
            pausedByLifecycle = true
            pauseStory()
        } else {
            player?.pause()
            handler.removeCallbacks(imageRunnable)
            progressHandler.removeCallbacksAndMessages(null)
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (pausedByLifecycle) {
            pausedByLifecycle = false
            if (!isKeyboardVisible) resumeStory()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        releasePlayer()
        handler.removeCallbacksAndMessages(null)
        progressHandler.removeCallbacksAndMessages(null)
    }

    override fun finish() {
        val root = binding.root
        if (RTVariable.IS_STATUS_PROFILE_CLICKED) {
            RTVariable.IS_STATUS_VIEWER_FINISHED = true
        }

        val centerX = intent.getIntExtra("start_x", 0).toFloat()
        val centerY = intent.getIntExtra("start_y", 0).toFloat()
        val bubbleW = intent.getIntExtra("start_width", 100).toFloat()
        val bubbleH = intent.getIntExtra("start_height", 100).toFloat()

        root.translationY = 0f
        root.scaleX = 1f
        root.scaleY = 1f
        root.alpha = 1f

        val bubbleLeft = centerX - bubbleW / 2f
        val bubbleTop = centerY - bubbleH / 2f

        val screenW = root.width.toFloat()
        val screenH = root.height.toFloat()
        // finish() can be reached during startup when there is no playable Story.
        // In that case the decor has not completed its first layout pass yet.
        if (screenW <= 0f || screenH <= 0f) {
            super.finish()
            overridePendingTransition(0, 0)
            return
        }
        val targetScaleX = bubbleW / screenW
        val targetScaleY = bubbleH / screenH

        val location = IntArray(2)
        root.getLocationOnScreen(location)
        val viewScreenX = location[0].toFloat()
        val viewScreenY = location[1].toFloat()

        val targetTransX = bubbleLeft - viewScreenX
        val targetTransY = bubbleTop - viewScreenY

        val maxRadius = maxOf(
            hypot(centerX - viewScreenX, centerY - viewScreenY),
            hypot(centerX - (viewScreenX + screenW), centerY - viewScreenY),
            hypot(centerX - viewScreenX, centerY - (viewScreenY + screenH)),
            hypot(centerX - (viewScreenX + screenW), centerY - (viewScreenY + screenH))
        )

        root.pivotX = 0f
        root.pivotY = 0f

        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 100L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animation ->
                val fraction = animation.animatedFraction

                val currScaleX = 1f + (targetScaleX - 1f) * fraction
                val currScaleY = 1f + (targetScaleY - 1f) * fraction
                val currTransX = targetTransX * fraction
                val currTransY = targetTransY * fraction

                root.scaleX = currScaleX
                root.scaleY = currScaleY
                root.translationX = currTransX
                root.translationY = currTransY

                val localCenterX = (centerX - currTransX - viewScreenX) / currScaleX
                val localCenterY = (centerY - currTransY - viewScreenY) / currScaleY

                val currRadius = maxRadius * (1f - fraction)

                root.outlineProvider = CircleOutlineProvider(
                    localCenterX.toInt(), localCenterY.toInt(), currRadius
                )
                root.clipToOutline = true
                root.invalidateOutline()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    root.clipToOutline = false

                    root.scaleX = 0f
                    root.scaleY = 0f
                    root.translationX = 0f
                    root.translationY = 0f

                    super@PlayStatusActivity.finish()
                    overridePendingTransition(0, 0)
                }
            })
            start()
        }
    }
}