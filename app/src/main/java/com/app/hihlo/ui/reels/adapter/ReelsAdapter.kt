package com.app.hihlo.ui.reels.adapter
import android.annotation.SuppressLint
import android.graphics.Outline
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.RotateAnimation
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.RecyclerView
import com.app.hihlo.R
import com.app.hihlo.databinding.ItemReelBinding
import com.app.hihlo.model.home.response.Story
import com.app.hihlo.ui.signUpToHome.LoginResponse
import com.app.hihlo.model.reel.response.Reel
import com.app.hihlo.model.staticModel.reelSideOptionsList
import com.app.hihlo.preferences.LOGIN_DATA
import com.app.hihlo.utils.createPinkProgressDrawable
import com.app.hihlo.preferences.Preferences
import com.app.hihlo.ui.HomeNew.adapter.PostsAdapter.CustomTypefaceSpan
import com.app.hihlo.utils.RTVariable
import com.app.hihlo.utils.UserDataManager
import android.graphics.Bitmap
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.Glide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Stable playback identity of a reel: its server id. Used as the pool key and as the
 * MediaItem mediaId, so player ownership survives list refreshes, deletions and reordering.
 * Falls back to the asset URL only if a reel arrives without an id.
 */
fun reelPlaybackKey(reel: Reel): String =
    if (reel.id > 0) "reel:${reel.id}" else "url:${reel.assetUrl}"

class ReelAdapter(
    private val currentUserId: String,
    private val reels: MutableList<Reel>,
    private var exoPlayer: ExoPlayer,
    private val followSelected: (Int, Int, Int) -> Unit,
    private val addReelSelected: (String) -> Unit,
    private val openSideOptions: (Int, Int, View) -> Unit,
    private val openProfile: (String) -> Unit,
    private val openStatus: (String, Int, View) -> Unit,
    private val shareReelSelected: (String) -> Unit,
    val from: String,
    private val getSelected: (Int, Int, Int, Int) -> Unit
) : RecyclerView.Adapter<ReelAdapter.ReelViewHolder>() {

    var currentPlayingPosition: Int = -1
    var currentViewHolder: ReelViewHolder? = null

    fun setPlayer(player: ExoPlayer) {
        if (exoPlayer === player) return
        currentViewHolder?.let { holder ->
            holder.playerView.setKeepContentOnPlayerReset(true)
            holder.detachPlayer()
        }
        exoPlayer = player
        notifyItemRangeChanged(0, reels.size)
    }
    /**
     * Point the adapter at another (pre-prepared) pool player WITHOUT rebinding every item.
     * Holders remember which player their listener is on, so call order does not matter.
     */
    fun swapPlayer(player: ExoPlayer) {
        exoPlayer = player
    }

    /**
     * Pool lookup set by ReelsFragment: (reel key) -> (player, url) already prepared for THAT
     * reel, or null. Keyed by the reel's stable id (see [reelPlaybackKey]), never by adapter
     * position, so a page can only ever show the player that holds its own reel.
     */
    var poolPlayerFor: ((String) -> Pair<ExoPlayer, String>?)? = null

    /** Set by ReelsFragment: apply a new mute setting to the active reel through the pool. */
    var onMuteChanged: ((Boolean) -> Unit)? = null

    // Which page currently has each player's video surface. A player renders to one surface
    // only, so when a page takes a player the previous page must let go of it.
    private val surfaceOwner = HashMap<ExoPlayer, ReelViewHolder>()

    /**
     * Give every bound page the pool player prepared for it (paused, first frame shown) and
     * take players away from pages that are no longer in the pool window. Cheap: no rebind.
     * Call after the pool window moves (page selected, list replaced).
     */
    fun syncPoolPlayers() {
        val rv = attachedRecyclerView ?: return
        val holders = (0 until rv.childCount).mapNotNull {
            rv.getChildViewHolder(rv.getChildAt(it)) as? ReelViewHolder
        }
        // Detach first, so a player moving to another page is never on two surfaces.
        val wanted = holders.associateWith { h ->
            val key = h.boundReelKey
            if (key == null || h.isImageReel) null else poolPlayerFor?.invoke(key)
        }
        wanted.forEach { (h, target) ->
            if (target == null || !h.isAttachedTo(target.first, target.second)) h.detachPlayer()
        }
        wanted.forEach { (h, target) ->
            val pos = h.bindingAdapterPosition
            if (target != null) {
                h.attachPlayer(target.first, target.second)
                h.playerView.isVisible = true
                h.playerView.alpha = 1f
                if (pos != currentPlayingPosition) h.showThumbnail()
            } else if (pos != currentPlayingPosition) {
                h.playerView.isVisible = false
                h.playerView.alpha = 0f
                h.showThumbnail()
            }
        }
    }

    /**
     * A page coming back on screen may be a cached view that was NOT re-bound, still holding a
     * player that has since been given another reel. Re-validate before it can be seen: drop
     * a player whose MediaItem is not this page's reel, then take this reel's own player if the
     * pool has one (without stealing it from the visible page).
     */
    override fun onViewAttachedToWindow(holder: ReelViewHolder) {
        super.onViewAttachedToWindow(holder)
        holder.dropPlayerIfNotMine()
        val key = holder.boundReelKey ?: return
        if (holder.isImageReel) return
        val target = poolPlayerFor?.invoke(key) ?: return
        if (holder.isAttachedTo(target.first, target.second)) return
        val owner = surfaceOwner[target.first]
        if (owner != null && owner === currentViewHolder && owner !== holder) return
        holder.attachPlayer(target.first, target.second)
        holder.playerView.isVisible = true
        holder.playerView.alpha = 1f
        if (holder.bindingAdapterPosition != currentPlayingPosition) holder.showThumbnail()
    }

    /** Detach every page from its player (screen destroyed). Prevents leaking views / players. */
    fun releasePoolPlayers() {
        surfaceOwner.values.toList().forEach { it.detachPlayer() }
        surfaceOwner.clear()
        currentViewHolder = null
    }

    /**
     * Make [holder] the visible, playing page. If its pool player is already on its surface
     * with a frame drawn, nothing is hidden or re-attached, so the swipe ends with no flash.
     */
    fun showAsCurrent(holder: ReelViewHolder) {
        currentViewHolder = holder
        if (holder.isImageReel) {
            // Photo reel: no video. Do not take a neighbour's player off its page.
            holder.detachPlayer()
            holder.playerView.isVisible = false
            holder.hideLoader()
            holder.updateMuteIcon()
            return
        }
        holder.playerView.isVisible = true
        holder.playerView.alpha = 1f
        holder.playerView.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
        holder.playerView.resizeMode = currentResizeMode
        // Only the player that holds THIS page's reel may be attached here. If the pool has
        // none yet (still loading the window), the page keeps its cover and waits for the next
        // syncPoolPlayers(); it never borrows another reel's player.
        val target = holder.boundReelKey?.let { poolPlayerFor?.invoke(it) }
        if (target != null) {
            if (!holder.isAttachedTo(target.first, target.second)) {
                holder.attachPlayer(target.first, target.second)
            }
        } else {
            holder.detachPlayer()
        }
        if (holder.hasFrame()) holder.hideThumbnail() else holder.showThumbnail()
        val p = holder.playerView.player
        if (p != null && (p.playbackState == Player.STATE_BUFFERING || p.playerError != null)) {
            holder.showLoader() // appears only if still stalled after 500 ms
        } else {
            holder.hideLoader()
        }
        applyCornerRadiusToViewHolder(holder)
        holder.updateMuteIcon()
        holder.updateProgress(0f)
    }

    // Login JSON was parsed from SharedPreferences several times per bind (jank while swiping).
    private var cachedLogin: LoginResponse? = null
    private fun login(context: android.content.Context): LoginResponse? {
        if (cachedLogin == null) {
            cachedLogin = Preferences.getCustomModelPreference<LoginResponse>(context, LOGIN_DATA)
        }
        return cachedLogin
    }

    var adapterPosition: Int = 0
    private val storiesList: MutableList<Story> = mutableListOf()
    private var systemStatusBarHeight = 0
    private var systemNavBarHeight = 0
    var currentResizeMode: Int = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM

    fun setSystemInsets(statusBarHeight: Int, navBarHeight: Int) {
        if (systemStatusBarHeight != statusBarHeight || systemNavBarHeight != navBarHeight) {
            systemStatusBarHeight = statusBarHeight
            systemNavBarHeight = navBarHeight
            notifyItemRangeChanged(0, reels.size)
        }
    }

    inner class ReelViewHolder(val binding: ItemReelBinding) : RecyclerView.ViewHolder(binding.root) {
        val playerView = binding.playerView
        val loader = binding.videoLoader

        init {
            playerView.setKeepContentOnPlayerReset(true)
            applyCornerRadiusToViewHolder(this)
        }

        // Instagram-style buffering indicator: only if the visible reel is still stalled after
        // 500 ms, so preloaded reels (which start at once) never flash a spinner.
        private val showLoaderRunnable = Runnable {
            val p = listenerPlayer
            val stalled = p != null && (p.playbackState == Player.STATE_BUFFERING || p.playerError != null)
            if (bindingAdapterPosition == currentPlayingPosition && stalled) {
                loader.visibility = View.VISIBLE
            }
        }

        fun showLoader() {
            loader.removeCallbacks(showLoaderRunnable)
            loader.postDelayed(showLoaderRunnable, 500)
        }

        fun hideLoader() {
            loader.removeCallbacks(showLoaderRunnable)
            loader.visibility = View.GONE
        }
//        private val title = binding.title
        private val userName = binding.userName
        private val locationIcon = binding.locationIcon
        private val userLocation = binding.userLocation
        private val timeIcon = binding.timeIcon
        private val postTime = binding.postTime
        private val captionCollapsed = binding.captionCollapsed
        private val moreLessText = binding.moreLessText
        private val captionExpanded = binding.captionExpanded
        private val lessText = binding.lessText
//        private val addReelButton = binding.addReelButton
        private val sideOptions = binding.sideOptions
        private val userImageCardView = binding.userImageCardView
        private val userImage = binding.userImage
        private val nameLayout = binding.nameLayout
        private val onlineStatusImage = binding.onlineStatusImage
        val cardReelContainer = binding.cardReelContainer
        private val captionContainer = binding.captionContainer
        val muteUnmuteIcon = binding.muteUnmuteIcon
        val muteVolumeButton = binding.muteVolumeButton
        private val reelImageView = binding.reelImageView
        private val userDetailsLayout = binding.userDetailsLayout
        val followButtonLayout = binding.followButtonLayout
        val shadowLayerLayout = binding.shadowLayerLayout
        val followButtonImage = binding.followButtonImage
        val sideOptionsRecycler = binding.sideOptionsRecycler
        val shareReel = binding.shareReel
        val heartOverlay = binding.heartOverlay
        val likeAnimationView = binding.likeAnimationView
        val videoTouchArea = binding.videoTouchArea
        val reelProgressBar = binding.reelProgressBar
        var sideOptionAdapter:SideOptionsAdapter?=null


        private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        private var muteIconJob: Job? = null
        private var muteIconJob2: Job? = null

        private val playerListener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (bindingAdapterPosition != currentPlayingPosition) return
                playerView.resizeMode = currentResizeMode
                if (videoSize.width > 0 && videoSize.height > 0) {
                    applyFixedWidth(reelImageView)
                }
                applyCornerRadiusToViewHolder(this@ReelViewHolder)
            }

            override fun onPlaybackStateChanged(state: Int) {
                // Stale callbacks (a neighbour's or a previously attached player's) are ignored.
                val mine = pagePlayer() ?: return

                when (state) {
                    Player.STATE_BUFFERING -> {
                        showLoader()
                    }
                    Player.STATE_READY -> {
                        playerView.alpha = 1f
                        hideLoader()
                    }
                    Player.STATE_ENDED -> {
                        mine.seekTo(0)
                        mine.play()
                    }

                    Player.STATE_IDLE -> {
                    }
                }
            }

            override fun onRenderedFirstFrame() {
                // This listener only sits on the player attached to THIS page, so the frame is
                // on this page's surface: the cover can go, also for a preloaded neighbour.
                if (playerView.player === listenerPlayer) frameDrawn = true
                playerView.alpha = 1f
                hideLoader()
                hideThumbnail()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && pagePlayer() != null) {
                    muteIconJob?.cancel()
                    muteUnmuteIcon.isVisible = false
                    playerView.alpha = 1f
                    hideLoader()
                    hideThumbnail()
                }
            }
        }


        @OptIn(UnstableApi::class)
        fun bind(reel: Reel, isCurrent: Boolean, adapter_position: Int) {
            reelImageView.animate().cancel()
            reelImageView.setImageDrawable(null)
            reelImageView.alpha = 0f
            reelImageView.isVisible = false
            playerView.setKeepContentOnPlayerReset(true)
            boundIsImage = reel.assetType.equals("I", ignoreCase = true) || reel.assetType.equals("image", ignoreCase = true)
            boundReelKey = reelPlaybackKey(reel)
            boundThumb = if (boundIsImage) null else reel.thumbnail?.trim()?.takeIf { it.isNotEmpty() }
            //RTVariable.REELS_POSITION = adapterPosition
            if (from=="profile"){
//                addReelButton.alpha = 0.5f
                if (reel.creatorId== login(userLocation.context)?.payload?.userId) userLocation.isVisible=false else userLocation.isVisible=true
                Log.e("LOCATION", "LOCATION>>>${ reel.creator.city}, ${reel.creator.country}")
                val loginData = login(userLocation.context)?.payload
                val isOwnReel = reel.creatorId == loginData?.userId
                val locStr = listOfNotNull(
                    reel.creator.city?.takeIf { it.isNotBlank() && it != "null" }
                        ?: if (isOwnReel) loginData?.city?.takeIf { it.isNotBlank() && it != "null" } else null,
                    reel.creator.country?.takeIf { it.isNotBlank() && it != "null" }
                        ?: if (isOwnReel) loginData?.country?.takeIf { it.isNotBlank() && it != "null" } else null
                ).joinToString(", ")
                if (locStr.isNotEmpty()) {
                    locationIcon.visibility = android.view.View.VISIBLE
                    userLocation.visibility = android.view.View.VISIBLE
                    userLocation.text = locStr
                } else {
                    locationIcon.visibility = android.view.View.GONE
                    userLocation.visibility = android.view.View.GONE
                }
                
                val timeStr = com.app.hihlo.utils.TimeUtils.getRelativeTime(reel.createdAt)
                if (timeStr.isNotEmpty()) {
                    timeIcon.visibility = android.view.View.VISIBLE
                    postTime.visibility = android.view.View.VISIBLE
                    postTime.text = timeStr
                } else {
                    timeIcon.visibility = android.view.View.GONE
                    postTime.visibility = android.view.View.GONE
                }
            }else{
                Log.e("LOCATION", "LOCATION>>>${ reel.creator.city}, ${reel.creator.country}")
                val loginData2 = login(userLocation.context)?.payload
                val isOwnReel2 = reel.creatorId == loginData2?.userId
                val locStr2 = listOfNotNull(
                    reel.creator.city?.takeIf { it.isNotBlank() && it != "null" }
                        ?: if (isOwnReel2) loginData2?.city?.takeIf { it.isNotBlank() && it != "null" } else null,
                    reel.creator.country?.takeIf { it.isNotBlank() && it != "null" }
                        ?: if (isOwnReel2) loginData2?.country?.takeIf { it.isNotBlank() && it != "null" } else null
                ).joinToString(", ")
                if (locStr2.isNotEmpty()) {
                    locationIcon.visibility = android.view.View.VISIBLE
                    userLocation.visibility = android.view.View.VISIBLE
                    userLocation.text = locStr2
                } else {
                    locationIcon.visibility = android.view.View.GONE
                    userLocation.visibility = android.view.View.GONE
                }
                
                val timeStr = com.app.hihlo.utils.TimeUtils.getRelativeTime(reel.createdAt)
                if (timeStr.isNotEmpty()) {
                    timeIcon.visibility = android.view.View.VISIBLE
                    postTime.visibility = android.view.View.VISIBLE
                    postTime.text = timeStr
                } else {
                    timeIcon.visibility = android.view.View.GONE
                    postTime.visibility = android.view.View.GONE
                }
//                addReelButton.alpha = 1f
            }
            userName.text = reel.creator.name
//            caption.text = reel.caption
            Glide.with(itemView.context).load(reel.creator.profileImage).placeholder(R.drawable.profile_placeholder).error(R.drawable.profile_placeholder).into(userImage)
            val story = storiesList?.find { story -> story.user_id == reel.creatorId }
            userImageCardView.background =
                if(reel.creator.isStoryUploaded==1){
                    /*val padding = 6.toPx(root.context)
                    userImageCardView.setPadding(
                        padding,
                        padding,
                        padding,
                        padding
                    )
                    val sizeInDp = 42
                    val scale = root.context.resources.displayMetrics.density
                    val sizeInPx = (sizeInDp * scale).toInt()
                    val params = innerCard.layoutParams
                    params.width = sizeInPx
                    params.height = sizeInPx
                    innerCard.layoutParams = params */
                    if (story != null && story.is_seen == 0) {
                        itemView.context.resources.getDrawable(R.drawable.gredient_circle, null)
                    } else {
                        itemView.context.resources.getDrawable(R.drawable.gredient_circle_black, null)
                    }
                }else{
                    /*userImageCardView.setPadding(0, 0, 0, 0)
                    val sizeInDp = 55
                    val scale = root.context.resources.displayMetrics.density
                    val sizeInPx = (sizeInDp * scale).toInt()
                    val params = innerCard.layoutParams
                    params.width = sizeInPx
                    params.height = sizeInPx
                    innerCard.layoutParams = params */
                    itemView.context.resources.getDrawable(R.drawable.gredient_circle_transparent, null)
                }
            if (reel.creatorId.toString() == currentUserId){
                followButtonLayout.isVisible = false
            }else if (reel.isFollowing!=1){
                followButtonImage.setImageResource(R.drawable.ic_follow_user)
            }else{
                followButtonImage.setImageResource(R.drawable.ic_following_user)
            }
            when (reel.creator.user_live_status) {
                "1" -> onlineStatusImage.setImageResource(R.drawable.online_status_green)
                "2", "3" -> onlineStatusImage.setImageResource(R.drawable.offline_status_red)
//                "3" -> onlineStatusImage.setImageResource(R.drawable.busy_status)
            }
            followButtonLayout.setOnClickListener {
                if (reel.isFollowing!=1){
//                    localFollowList.add(reel.creatorId)
                    updateFollowingStatus(reel.creatorId, 1)
                    followSelected(reel.creatorId, position, 2)
                }else{
                    updateFollowingStatus(reel.creatorId, 2)
                    followSelected(reel.creatorId, position, 1)
                }
            }
            val dpClickListener = View.OnClickListener {
                RTVariable.USER_ID = reel.creatorId.toString()
                openStatus(reel.creatorId.toString(), reel.creator.isStoryUploaded, userImage)
            }
            userImage.setOnClickListener(dpClickListener)
            userImageCardView.setOnClickListener(dpClickListener)

            val nameClickListener = View.OnClickListener {
                RTVariable.USER_ID = reel.creatorId.toString()
                openProfile(reel.creatorId.toString())
            }
            userName.setOnClickListener(nameClickListener)

            // Blank space in user details area (below name, country, date timestamp) does nothing (no profile, no status, no play/pause)
            nameLayout.setOnClickListener(null)
            userLocation.setOnClickListener(null)
            locationIcon.setOnClickListener(null)
            postTime.setOnClickListener(null)
            timeIcon.setOnClickListener(null)
            userDetailsLayout.setOnClickListener { /* no-op */ }

            val density = itemView.resources.displayMetrics.density
            val dynamicTopMargin = if (systemStatusBarHeight > 0) {
                systemStatusBarHeight + (10f * density).toInt()
            } else {
                (44f * density).toInt()
            }
            shareReel.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = dynamicTopMargin
            }
            videoTouchArea.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = dynamicTopMargin + (30f * density).toInt()
            }

            /*shareReel.setOnClickListener {
                shareReelSelected(reel.assetUrl)
            }*/

            shareReel.setOnClickListener {
                shareReelSelected(reel.mediaUrl())
            }

            val lp = cardReelContainer.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
            if (lp != null && (lp.topMargin != 0 || lp.bottomMargin != 0 || lp.leftMargin != 0 || lp.rightMargin != 0)) {
                lp.topMargin = 0
                lp.bottomMargin = 0
                lp.leftMargin = 0
                lp.rightMargin = 0
                cardReelContainer.layoutParams = lp
            }

            if (!reel.caption.isNullOrEmpty()) {
                val fullText = reel.caption
                captionContainer.visibility = View.VISIBLE
                captionCollapsed.text = fullText
                captionCollapsed.maxLines = 1
                captionCollapsed.ellipsize = TextUtils.TruncateAt.END
                captionCollapsed.visibility = View.VISIBLE
                captionExpanded.visibility = View.GONE
                moreLessText.visibility = View.GONE
                lessText.visibility = View.GONE
                moreLessText.text = "More"
                shadowLayerLayout.visibility = View.GONE

                val openMoreAction = View.OnClickListener {
                    getSelected(11, reel.id, position, reel.isLiked)
                }
                moreLessText.setOnClickListener(openMoreAction)
                lessText.setOnClickListener(openMoreAction)
                captionCollapsed.setOnClickListener(openMoreAction)

                val hasNewlines = fullText.contains("\n")
                if (hasNewlines) {
                    moreLessText.visibility = View.VISIBLE
                }

                captionCollapsed.post {
                    val layout = captionCollapsed.layout
                    if (layout != null) {
                        val isTruncated = hasNewlines || layout.lineCount > 1 || (layout.lineCount == 1 && layout.getEllipsisCount(0) > 0)
                        moreLessText.visibility = if (isTruncated) View.VISIBLE else View.GONE
                    }
                }
            } else {
                captionContainer.visibility = View.GONE
                captionCollapsed.text = ""
                captionExpanded.text = ""
                captionCollapsed.setOnClickListener(null)
                moreLessText.setOnClickListener(null)
                lessText.setOnClickListener(null)
                moreLessText.visibility = View.GONE
                lessText.visibility = View.GONE
                shadowLayerLayout.visibility = View.GONE
            }

            playerView.useController = false
            playerView.resizeMode = currentResizeMode

            val gestureDetector = GestureDetector(
                itemView.context,
                object : GestureDetector.SimpleOnGestureListener() {
                    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                        setPlayerViewClick(muteUnmuteIcon, false, adapterPosition)
                        return true
                    }

                    override fun onDoubleTap(e: MotionEvent): Boolean {
                        likeAnimationView.playAt(e.x, e.y)
                        if (reels[position].isLiked != 1) {
                            getSelected(0, reel.id, position, reels[position].isLiked)
                        }
                        return true
                    }
                }
            )

            // Reset zoom to original ratio on every bind (switching reels).
            playerView.scaleX = 1f
            playerView.scaleY = 1f

            // Pinch-to-zoom: scale playerView between 1f (fit/original) and 3f (max zoom).
            var currentScale = 1f
            val scaleGestureDetector = android.view.ScaleGestureDetector(
                itemView.context,
                object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                        currentScale = (currentScale * detector.scaleFactor).coerceIn(1f, 3f)
                        playerView.scaleX = currentScale
                        playerView.scaleY = currentScale
                        return true
                    }
                }
            )

            val touchListener = View.OnTouchListener { _, event ->
                scaleGestureDetector.onTouchEvent(event)
                if (!scaleGestureDetector.isInProgress) {
                    gestureDetector.onTouchEvent(event)
                }
                true
            }
            // Only set touch on videoTouchArea (the designated center green-bordered box area)
            // so top bar, side action buttons, and bottom user details do NOT trigger play/pause.
            videoTouchArea.setOnTouchListener(touchListener)

            Glide.with(itemView.context).clear(reelImageView)
            reelImageView.setImageDrawable(null)

            if (reel.assetType.equals("I", ignoreCase = true) || reel.assetType.equals("image", ignoreCase = true)) {
                reelImageView.isVisible = true
                reelImageView.alpha = 1f
                playerView.isVisible = false
                hideLoader()
                Glide.with(itemView.context)
                    .load(reel.assetUrl)
                    .listener(object : com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable> {
                        override fun onLoadFailed(e: com.bumptech.glide.load.engine.GlideException?, model: Any?, target: com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable>, isFirstResource: Boolean): Boolean = false
                        override fun onResourceReady(resource: android.graphics.drawable.Drawable, model: Any, target: com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable>?, dataSource: com.bumptech.glide.load.DataSource, isFirstResource: Boolean): Boolean {
                            applyFixedWidth(reelImageView)
                            return false
                        }
                    })
                    .into(reelImageView)
            } else {
                // Video Reels render directly in PlayerView from the shared prefetched player.
                // No thumbnail or preview frame is requested or displayed.
                reelImageView.animate().cancel()
                reelImageView.setImageDrawable(null)
                reelImageView.alpha = 0f
                reelImageView.isVisible = false
                playerView.setKeepContentOnPlayerReset(true)
            }

                // The page shows ONLY the player that holds its own reel (looked up by reel key).
                val preloaded = if (boundIsImage) null else boundReelKey?.let { poolPlayerFor?.invoke(it) }
                if (isCurrent && !boundIsImage) {
                    playerView.isVisible = true
                    playerView.alpha = 1f
                    playerView.setKeepContentOnPlayerReset(true)
                    showThumbnail()
                    hideLoader()
                    playerView.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                    if (preloaded != null) {
                        attachPlayer(preloaded.first, preloaded.second)
                    } else {
                        detachPlayer() // wait for syncPoolPlayers(); never borrow another reel's player
                    }
                    if (hasFrame()) hideThumbnail()
                    currentViewHolder = this
                } else {
                    if (isCurrent) currentViewHolder = this
                    // Neighbour page: if the pool already prepared its reel, put that player on
                    // this page now so the swipe reveals the real first frame, not a black page.
                    if (preloaded != null) {
                        if (!isAttachedTo(preloaded.first, preloaded.second)) {
                            detachPlayer()
                            attachPlayer(preloaded.first, preloaded.second)
                        }
                        playerView.isVisible = true
                        playerView.alpha = 1f
                    } else {
                        detachPlayer()
                        playerView.isVisible = false
                        playerView.alpha = 0f
                    }
                    hideLoader()
                    // Cover stays on top until the first frame is drawn (see onRenderedFirstFrame).
                    if (!boundIsImage) showThumbnail()
                    userDetailsLayout.isVisible = true
                    sideOptionsRecycler.isVisible = true
                }
            sideOptionAdapter = SideOptionsAdapter(reelSideOptionsList, reel.id, adapterPosition, reels[position].isLiked, from, reels[position].creatorId, currentUserId, reels[position].likesCount, reels[position].commentsCount) {
                if (it == 0 && reels[position].isLiked != 1) {
                    likeAnimationView.playAt()
                }
                getSelected(it, reel.id, position, reels[position].isLiked)
            }
            // swapAdapter keeps the inner item views (same view type) instead of inflating
            // the side buttons again on every bind.
            sideOptionsRecycler.swapAdapter(sideOptionAdapter, false)

            // Volume is owned by the pool (only the visible reel is audible); binding a page
            // must not touch any player's volume. Just reflect the saved mute setting.
            val isMuted = UserDataManager.isReelMute(itemView.context)
            muteVolumeButton.setImageResource(if (isMuted) R.drawable.volume_unmute else R.drawable.volume_mute)
            muteVolumeButton.setOnClickListener {
                toggleMute(muteVolumeButton)
            }
            sideOptions.setOnClickListener {
                openSideOptions(reel.id, position, sideOptions)
            }
            if (UserDataManager.isPaused(itemView.context) || pagePlayer()?.playWhenReady != true) {
                muteUnmuteIcon.setImageResource(R.drawable.ic_reel_play)
                muteUnmuteIcon.isVisible = true
            } else {
                muteUnmuteIcon.isVisible = false
            }

            reelProgressBar.setProgressRatio(0f)
            // Scrubbing acts only on this page's own player, and only while it is the visible reel.
            reelProgressBar.onScrubStart = { ratio ->
                pagePlayer()?.let { p ->
                    val duration = p.duration
                    if (duration > 0) p.seekTo((ratio * duration).toLong())
                }
            }
            reelProgressBar.onScrub = { ratio ->
                pagePlayer()?.let { p ->
                    val duration = p.duration
                    if (duration > 0) p.seekTo((ratio * duration).toLong())
                }
            }
            reelProgressBar.onScrubEnd = { ratio ->
                pagePlayer()?.let { p ->
                    val duration = p.duration
                    if (duration > 0) {
                        p.seekTo((ratio * duration).toLong())
                        if (p.playWhenReady) p.play()
                    }
                }
            }
        }
        // Prefer the CDN playback URL, but fall back to the original asset URL.
        fun Reel.mediaUrl(): String =
            if (assetType.equals("I", ignoreCase = true) || assetType.equals("image", ignoreCase = true)) {
                assetUrl.trim()
            } else {
                playback_url?.trim()?.takeIf { it.isNotEmpty() } ?: assetUrl.trim()
            }

        fun setControlsVisibility(visible: Boolean, animate: Boolean = true) {
            val targetAlpha = if (visible) 1f else 0f
            val duration = if (animate) 180L else 0L

            userDetailsLayout.animate().cancel()
            sideOptionsRecycler.animate().cancel()
            muteVolumeButton.animate().cancel()
            sideOptions.animate().cancel()
            shareReel.animate().cancel()
            reelProgressBar.animate().cancel()
            shadowLayerLayout.animate().cancel()

            if (visible) {
                userDetailsLayout.visibility = View.VISIBLE
                sideOptionsRecycler.visibility = View.VISIBLE
                muteVolumeButton.visibility = View.VISIBLE
                sideOptions.visibility = View.VISIBLE
                shareReel.visibility = View.VISIBLE
                reelProgressBar.visibility = View.VISIBLE
                videoTouchArea.visibility = View.VISIBLE
            }

            if (duration > 0) {
                userDetailsLayout.animate().alpha(targetAlpha).setDuration(duration).withEndAction {
                    if (!visible) userDetailsLayout.visibility = View.GONE
                }.start()
                sideOptionsRecycler.animate().alpha(targetAlpha).setDuration(duration).withEndAction {
                    if (!visible) sideOptionsRecycler.visibility = View.GONE
                }.start()
                muteVolumeButton.animate().alpha(targetAlpha).setDuration(duration).withEndAction {
                    if (!visible) muteVolumeButton.visibility = View.GONE
                }.start()
                sideOptions.animate().alpha(targetAlpha).setDuration(duration).withEndAction {
                    if (!visible) sideOptions.visibility = View.GONE
                }.start()
                shareReel.animate().alpha(targetAlpha).setDuration(duration).withEndAction {
                    if (!visible) shareReel.visibility = View.GONE
                }.start()
                reelProgressBar.animate().alpha(targetAlpha).setDuration(duration).withEndAction {
                    if (!visible) reelProgressBar.visibility = View.GONE
                }.start()
                if (!visible) {
                    videoTouchArea.visibility = View.GONE
                    shadowLayerLayout.visibility = View.GONE
                }
            } else {
                userDetailsLayout.alpha = targetAlpha
                sideOptionsRecycler.alpha = targetAlpha
                muteVolumeButton.alpha = targetAlpha
                sideOptions.alpha = targetAlpha
                shareReel.alpha = targetAlpha
                reelProgressBar.alpha = targetAlpha
                if (!visible) {
                    userDetailsLayout.visibility = View.GONE
                    sideOptionsRecycler.visibility = View.GONE
                    muteVolumeButton.visibility = View.GONE
                    sideOptions.visibility = View.GONE
                    shareReel.visibility = View.GONE
                    reelProgressBar.visibility = View.GONE
                    videoTouchArea.visibility = View.GONE
                    shadowLayerLayout.visibility = View.GONE
                }
            }
        }

        private var listenerPlayer: ExoPlayer? = null
        private var attachedUrl: String? = null
        // True once the attached player has drawn a frame on this page's surface.
        private var frameDrawn = false

        val isImageReel: Boolean get() = boundIsImage

        fun hasFrame(): Boolean = frameDrawn && playerView.player === listenerPlayer

        /** Detach the player if its current media is not this page's reel (stale page). */
        fun dropPlayerIfNotMine() {
            val p = playerView.player ?: return
            if (p.currentMediaItem?.mediaId != boundReelKey) {
                detachPlayer()
                if (!boundIsImage) showThumbnail()
            }
        }

        fun isAttachedTo(player: ExoPlayer, url: String?): Boolean =
            playerView.player === player && listenerPlayer === player &&
                surfaceOwner[player] === this && attachedUrl == url

        fun attachPlayer(player: ExoPlayer, url: String?) {
            if (playerView.player === player && listenerPlayer === player && surfaceOwner[player] === this) {
                if (url != null && url != attachedUrl) {
                    // Same pool player but a different reel loaded into it: wait for its frame.
                    if (attachedUrl != null) frameDrawn = false
                    attachedUrl = url
                }
                return
            }
            if (listenerPlayer != null) detachPlayer()
            // Take the player away from the page that had it (e.g. a cached, off-screen page).
            surfaceOwner[player]?.takeIf { it !== this }?.detachPlayer()
            surfaceOwner[player] = this
            listenerPlayer = player
            attachedUrl = url
            frameDrawn = false
            playerView.player = player
            player.addListener(playerListener)
        }

        fun detachPlayer() {
            listenerPlayer?.let { if (surfaceOwner[it] === this) surfaceOwner.remove(it) }
            listenerPlayer?.removeListener(playerListener)
            listenerPlayer = null
            attachedUrl = null
            frameDrawn = false
            playerView.player = null
        }

        fun updateProgress(positionMs: Long, durationMs: Long) {
            reelProgressBar.setTime(positionMs, durationMs)
        }

        fun updateProgress(ratio: Float) {
            reelProgressBar.setProgressRatio(ratio)
        }

        // Stable identity of the reel bound to this page (reel id). Used for every player lookup.
        var boundReelKey: String? = null
            private set

        // Cover image of the bound video reel (null for image reels / no cover from backend).
        private var boundThumb: String? = null
        private var boundIsImage = false

        fun showThumbnail() {
            reelImageView.animate().cancel()
            val thumb = boundThumb
            // Never put the cover on top of a video that is already showing frames.
            val videoAlreadyShowing = hasFrame()
            if (boundIsImage) return
            if (thumb.isNullOrBlank() || videoAlreadyShowing) {
                // No poster available: PlayerView retains the last decoded frame.
                reelImageView.setImageDrawable(null)
                reelImageView.alpha = 0f
                reelImageView.isVisible = false
                playerView.setKeepContentOnPlayerReset(true)
                return
            }
            reelImageView.scaleType = ImageView.ScaleType.CENTER_CROP
            reelImageView.imageMatrix = android.graphics.Matrix()
            reelImageView.alpha = 1f
            reelImageView.isVisible = true
            Glide.with(itemView.context)
                .load(thumb)
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .dontAnimate()
                .centerCrop()
                .into(reelImageView)
            playerView.setKeepContentOnPlayerReset(true)
        }

        fun hideThumbnail() {
            if (boundIsImage) return
            if (reelImageView.isVisible || reelImageView.alpha > 0f) {
                reelImageView.animate().cancel()
                reelImageView.animate()
                    .alpha(0f)
                    .setDuration(120)
                    .withEndAction {
                        reelImageView.isVisible = false
                        reelImageView.alpha = 0f
                    }
                    .start()
            }
        }

        fun updateMuteIcon() {
            val isMuted = UserDataManager.isReelMute(itemView.context)
            muteVolumeButton.setImageResource(if (isMuted) R.drawable.volume_unmute else R.drawable.volume_mute)
        }

        fun updateFollowingStatus(creatorIdToMatch: Int, status: Int) {
            reels.forEach { reel ->
                if (reel.creatorId == creatorIdToMatch) {
                    reel.isFollowing = status
                }
            }
            notifyDataSetChanged()
        }

        /**
         * Mute is a global setting (like Instagram). It is saved, then applied through the pool
         * to the visible reel's player only; neighbours stay at volume 0.
         */
        private fun toggleMute(muteVolumeButton: ImageView) {
            val newMuteState = !UserDataManager.isReelMute(itemView.context)
            UserDataManager.setReelMute(itemView.context, newMuteState)
            onMuteChanged?.invoke(newMuteState)
            muteVolumeButton.setImageResource(if (newMuteState) R.drawable.volume_unmute else R.drawable.volume_mute)
        }

        /**
         * This page's own player, but only while this page is the visible reel AND that player
         * is the active one. Taps, scrubs and long-presses go through this, so they can never
         * start or seek another reel's player (e.g. on a photo reel, or a stale page).
         */
        fun pagePlayer(): ExoPlayer? {
            val p = listenerPlayer ?: return null
            if (p !== exoPlayer || playerView.player !== p) return null
            if (bindingAdapterPosition != currentPlayingPosition) return null
            return p
        }

        fun setPlayerViewClick(muteUnmuteIcon: ImageView, forcePause: Boolean, adapter_position: Int) {
            val player = pagePlayer() ?: return
            val isActuallyPlaying = if (forcePause) true else (player.isPlaying || player.playWhenReady)

            if (isActuallyPlaying) {
                player.playWhenReady = false
                UserDataManager.setPause(itemView.context, true)
                muteUnmuteIcon.setImageResource(R.drawable.ic_reel_play)
                muteUnmuteIcon.isVisible = true
            } else {
                player.playWhenReady = true
                UserDataManager.setPause(itemView.context, false)
                muteUnmuteIcon.isVisible = false
            }
            val pos = bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                UserDataManager.setPosition(itemView.context, pos)
            }
        }
        fun release() {
            scope.cancel()
        }
        @SuppressLint("ClickableViewAccessibility")
        private fun setLongPressBehavior() {
            playerView.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        pagePlayer()?.playWhenReady = false
                        userDetailsLayout.isVisible=false
                        sideOptionsRecycler.isVisible=false
//                        playerView.hideController()
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        pagePlayer()?.playWhenReady = true
                        userDetailsLayout.isVisible=true
                        sideOptionsRecycler.isVisible=true
//                        playerView.showController()
                        true
                    }
                    else -> false
                }
            }
        }
    }

    /** Instagram-style double-tap heart burst animation. */
    private fun showHeartOverlay(heartView: View) {
        heartView.animate().cancel()
        heartView.scaleX = 0f
        heartView.scaleY = 0f
        heartView.alpha = 0f
        heartView.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(300)
            .setInterpolator(OvershootInterpolator(2f))
            .withEndAction {
                heartView.animate()
                    .alpha(0f)
                    .setDuration(500)
                    .setStartDelay(300)
                    .start()
            }
            .start()
    }

    private fun setDescriptionText(
        fullCaption: String,
        captionTextView: TextView,
        moreLessTextView: TextView,
        shadowLayerLayout: ConstraintLayout
    ) {
        // Set initial state: show full text to measure, hide More/Less button
        captionTextView.text = fullCaption
        captionTextView.maxLines = 1 // Initially limit to one line
        moreLessTextView.visibility = View.GONE

        // Post to ensure layout is available
        captionTextView.post {
            val layout = captionTextView.layout
            if (layout != null) {
                // Check if text exceeds one line
                val isTruncated = layout.lineCount > 1 ||
                        (layout.lineCount == 1 && layout.getEllipsisCount(0) > 0)

                if (isTruncated) {
                    // Text exceeds one line, show "More" button
                    moreLessTextView.visibility = View.VISIBLE
                    moreLessTextView.text = "More"

                    // Ensure initial display is one line with ellipsis
                    captionTextView.maxLines = 1
                    captionTextView.ellipsize = android.text.TextUtils.TruncateAt.END

                    moreLessTextView.setOnClickListener {
                        if (moreLessTextView.text == "More") {
                            // Show full text
                            captionTextView.maxLines = Integer.MAX_VALUE
                            captionTextView.ellipsize = null
                            captionTextView.text = fullCaption
                            moreLessTextView.text = "Less"
                            shadowLayerLayout.isVisible = true
//                            userDetailsLayout.setBackgroundColor(userDetailsLayout.context.getColor(R.color.white))
                        } else {
                            // Revert to one line with ellipsis
                            captionTextView.maxLines = 1
                            captionTextView.ellipsize = android.text.TextUtils.TruncateAt.END
                            captionTextView.text = fullCaption
                            moreLessTextView.text = "More"
                            shadowLayerLayout.isVisible = false
//                            userDetailsLayout.setBackgroundColor(userDetailsLayout.context.getColor(R.color.transparent))
                        }
                    }
                } else {
                    // Text fits in one line, no need for "More" button
                    captionTextView.maxLines = 1
                    captionTextView.ellipsize = null
                    captionTextView.text = fullCaption
                    moreLessTextView.visibility = View.GONE
                }
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ReelViewHolder {
        val binding = ItemReelBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ReelViewHolder(binding)
    }

    var isOnlyCurrentReelVisible: Boolean = false
    var activeReelPosition: Int = -1
    private var attachedRecyclerView: androidx.recyclerview.widget.RecyclerView? = null

    override fun onAttachedToRecyclerView(recyclerView: androidx.recyclerview.widget.RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        attachedRecyclerView = recyclerView
    }

    override fun onDetachedFromRecyclerView(recyclerView: androidx.recyclerview.widget.RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        if (attachedRecyclerView == recyclerView) {
            attachedRecyclerView = null
        }
    }

    fun setOnlyCurrentReelVisible(onlyCurrent: Boolean, activePos: Int = currentPlayingPosition) {
        isOnlyCurrentReelVisible = onlyCurrent
        activeReelPosition = activePos
        val rv = attachedRecyclerView ?: return
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val vh = rv.getChildViewHolder(child)
            if (vh != null) {
                if (onlyCurrent) {
                    if (vh.bindingAdapterPosition == activePos) {
                        child.visibility = View.VISIBLE
                        child.alpha = 1f
                    } else {
                        child.visibility = View.INVISIBLE
                        child.alpha = 0f
                    }
                } else {
                    child.visibility = View.VISIBLE
                    child.alpha = 1f
                }
            }
        }
    }

    override fun onBindViewHolder(holder: ReelViewHolder, position: Int) {
        val reel = reels[position]
        adapterPosition = position
        val isCurrent = position == currentPlayingPosition

        // Properly detach player from previous view
        if (isCurrent && holder != currentViewHolder) {
            currentViewHolder?.detachPlayer()
            currentViewHolder = holder
        }

        applyCornerRadiusToViewHolder(holder)
        holder.bind(reel, isCurrent, position)
        if (!areControlsVisible) {
            holder.setControlsVisibility(false, animate = false)
        }

        if (isOnlyCurrentReelVisible) {
            if (position == activeReelPosition) {
                holder.itemView.visibility = View.VISIBLE
                holder.itemView.alpha = 1f
            } else {
                holder.itemView.visibility = View.INVISIBLE
                holder.itemView.alpha = 0f
            }
        } else {
            holder.itemView.visibility = View.VISIBLE
            holder.itemView.alpha = 1f
        }
    }

    override fun onViewRecycled(holder: ReelViewHolder) {
        super.onViewRecycled(holder)
        Glide.with(holder.itemView.context).clear(holder.binding.reelImageView)
        holder.binding.reelImageView.setImageDrawable(null)
        holder.detachPlayer()
        if (holder == currentViewHolder) {
            currentViewHolder = null
        }
//        holder.release()
    }

    fun updateList(list: MutableList<Reel>){
        this.reels.clear()
        this.reels.addAll(list)
        notifyDataSetChanged()
    }

    fun updateReels(position: Int, isLike: Boolean) {
        reels[position].isLiked = if(isLike) 1 else 0
        notifyItemChanged(position)
    }

    fun appendReels(newReels: MutableList<Reel>) {
        val startIndex = reels.size                    // your internal list name (whatever you use)
        this.reels.addAll(newReels)
        notifyItemRangeInserted(startIndex, newReels.size)
    }

    fun getReel(position: Int): Reel? = reels.getOrNull(position)

    fun addItems(newItems: List<Reel>) {
        val start = this.reels.size
        this.reels.addAll(newItems)
        notifyItemRangeInserted(start, newItems.size)
    }
    fun updateLike(position: Int, updatedLikeStatus: Int) {
        if (position < 0 || position >= reels.size) return
        val previousStatus = reels[position].isLiked
        reels[position].isLiked = updatedLikeStatus
        if (previousStatus != updatedLikeStatus) {
            if (updatedLikeStatus == 1) {
                reels[position].likesCount++
            } else {
                reels[position].likesCount = (reels[position].likesCount - 1).coerceAtLeast(0)
            }
        }
        currentViewHolder?.sideOptionAdapter?.update(updatedLikeStatus, reels[position].likesCount)
    }
    fun updateComment(position: Int){
        reels[position].commentsCount++
        currentViewHolder?.sideOptionAdapter?.updateCommentCount()
    }

    fun updateCommentCount(position: Int, count: Int){
        reels[position].commentsCount = count
        currentViewHolder?.sideOptionAdapter?.updateCommentCountDeleted(count)
    }

    fun updateFollow(position: Int, isAlreadyFollowed: Int){
        if (isAlreadyFollowed==2){
            reels[position].isFollowing = 1
            currentViewHolder?.followButtonImage?.setImageResource(R.drawable.ic_following_user)
        }else{
            reels[position].isFollowing = 2
            currentViewHolder?.followButtonImage?.setImageResource(R.drawable.ic_follow_user)
        }
    }

    fun updateStories(stories_List: List<Story>) {
        Log.e("TAG", "updateStories size = ${stories_List.size}")
        storiesList.clear()
        storiesList.addAll(stories_List)
    }

    fun getDefaultVideoCornerRadius(context: android.content.Context): Float {
        return 0f
    }

    fun applyCornerRadiusToViewHolder(vh: ReelViewHolder, radiusPx: Float? = null) {
        val finalRadius = if (radiusPx != null && radiusPx > 0f) radiusPx else 0f

        fun clearOutlineRecursively(view: View) {
            view.clipToOutline = false
            view.outlineProvider = ViewOutlineProvider.BACKGROUND
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    clearOutlineRecursively(view.getChildAt(i))
                }
            }
        }

        if (finalRadius <= 0f) {
            vh.binding.cardReelContainer.radius = 0f
            vh.binding.cardReelContainer.cornerRadius = 0f
            clearOutlineRecursively(vh.binding.cardReelContainer)
            clearOutlineRecursively(vh.binding.playerView)
            clearOutlineRecursively(vh.binding.reelImageView)
            vh.binding.cardReelContainer.invalidate()
            return
        }

        vh.binding.cardReelContainer.radius = finalRadius
        vh.binding.cardReelContainer.cornerRadius = finalRadius

        val outline = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, finalRadius)
            }
        }

        fun applyRecursively(view: View) {
            view.outlineProvider = outline
            view.clipToOutline = true
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    applyRecursively(view.getChildAt(i))
                }
            }
        }

        applyRecursively(vh.binding.cardReelContainer)
        vh.binding.cardReelContainer.invalidate()
    }

    fun setVideoCornerRadius(radiusPx: Float) {
        currentViewHolder?.let { vh ->
            applyCornerRadiusToViewHolder(vh, radiusPx)
        }
        val rv = attachedRecyclerView ?: return
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val vh = rv.getChildViewHolder(child) as? ReelViewHolder
            if (vh != null) {
                applyCornerRadiusToViewHolder(vh, radiusPx)
            }
        }
    }

    fun setVideoCardMargins(top: Int, bottom: Int, left: Int, right: Int) {
        val applyTo = { vh: ReelViewHolder ->
            val lp = vh.binding.cardReelContainer.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
            if (lp != null) {
                if (lp.topMargin != top || lp.bottomMargin != bottom || lp.leftMargin != left || lp.rightMargin != right) {
                    lp.topMargin = top
                    lp.bottomMargin = bottom
                    lp.leftMargin = left
                    lp.rightMargin = right
                    vh.binding.cardReelContainer.layoutParams = lp
                    vh.binding.cardReelContainer.requestLayout()
                }
            }
        }
        currentViewHolder?.let { applyTo(it) }
        val rv = attachedRecyclerView ?: return
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val vh = rv.getChildViewHolder(child) as? ReelViewHolder
            if (vh != null) {
                applyTo(vh)
            }
        }
    }

    var areControlsVisible: Boolean = true
        private set

    fun setReelControlsVisible(visible: Boolean, animate: Boolean = true) {
        areControlsVisible = visible
        val vh = currentViewHolder ?: (attachedRecyclerView?.findViewHolderForAdapterPosition(currentPlayingPosition) as? ReelViewHolder)
        vh?.setControlsVisibility(visible, animate)
        val rv = attachedRecyclerView ?: return
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val childVh = rv.getChildViewHolder(child) as? ReelViewHolder
            childVh?.setControlsVisibility(visible, animate)
        }
    }

    fun setVideoResizeMode(resizeMode: Int) {
        currentResizeMode = resizeMode
        currentViewHolder?.binding?.playerView?.resizeMode = resizeMode
        val rv = attachedRecyclerView ?: return
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val vh = rv.getChildViewHolder(child) as? ReelViewHolder
            vh?.binding?.playerView?.resizeMode = resizeMode
        }
    }

    companion object {
        fun applyFixedWidth(imageView: ImageView) {
            imageView.post {
                val d = imageView.drawable ?: return@post
                val dwidth = d.intrinsicWidth
                val dheight = d.intrinsicHeight
                val vwidth = imageView.width - imageView.paddingLeft - imageView.paddingRight
                val vheight = imageView.height - imageView.paddingTop - imageView.paddingBottom
                if (dwidth <= 0 || dheight <= 0 || vwidth <= 0 || vheight <= 0) return@post

                // Zoom to fill container (exact match for PlayerView RESIZE_MODE_ZOOM)
                val scaleX = vwidth.toFloat() / dwidth.toFloat()
                val scaleY = vheight.toFloat() / dheight.toFloat()
                val scale = maxOf(scaleX, scaleY)
                val dx = imageView.paddingLeft + (vwidth - dwidth * scale) * 0.5f
                val dy = imageView.paddingTop + (vheight - dheight * scale) * 0.5f

                imageView.scaleType = ImageView.ScaleType.MATRIX
                val m = android.graphics.Matrix()
                m.setScale(scale, scale)
                m.postTranslate(dx, dy)
                imageView.imageMatrix = m
            }
        }
    }

    override fun getItemCount(): Int = reels.size
}



