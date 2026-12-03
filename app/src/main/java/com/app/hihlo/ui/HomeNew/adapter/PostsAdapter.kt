package com.app.hihlo.ui.HomeNew.adapter

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.MetricAffectingSpan
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.media3.common.Player
import androidx.recyclerview.widget.AsyncListDiffer
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.app.hihlo.R
import com.app.hihlo.ui.HomeNew.CustomRefreshHeader
import com.app.hihlo.databinding.AdapterNewUserPostBinding
import com.app.hihlo.model.home.response.MyStory
import com.app.hihlo.model.home.response.Post
import com.app.hihlo.model.home.response.Story
import com.app.hihlo.ui.signUpToHome.LoginResponse
import com.app.hihlo.preferences.LOGIN_DATA
import com.app.hihlo.preferences.Preferences
import com.app.hihlo.utils.UserDataManager
import com.app.hihlo.utils.RTVariable
import com.app.hihlo.utils.TimeUtils
import com.app.hihlo.utils.createPinkProgressDrawable
import com.bumptech.glide.Glide
import com.bumptech.glide.Priority
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.app.hihlo.utils.LikeButtonSparkleHelper


/**
 * Shared media URL resolver for feed playback and page prefetch.
 * Use only server playback_url values; Media3 requests and caches HLS segments or MP4 byte ranges.
 */
internal fun feedVideoUrlOf(post: Post): String? {
    fun valid(value: String?): String? = value
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.substringBefore(",")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    val mediaPlaybackUrls = post.media
        ?.sortedBy { it.sort_order ?: 0 }
        ?.mapNotNull { valid(it.playback_url) }
        .orEmpty()

    fun isHls(url: String) =
        url.substringBefore('?').substringBefore('#').endsWith(".m3u8", ignoreCase = true)

    return valid(post.playback_url)?.takeIf(::isHls)
        ?: mediaPlaybackUrls.firstOrNull(::isHls)
        ?: valid(post.playback_url)
        ?: mediaPlaybackUrls.firstOrNull()
}

class PostsAdapter(
    private val actionListener: PostActionListener? = null,
    private val onPostClick: ((Post) -> Unit)? = null,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    var isVideoMuted = false
    private var appContext: Context? = null

    private fun prebufferFirstVideo(posts: List<Post>) {
        val ctx = appContext ?: return
        // Warm the first playable chunks for a bounded set of videos in this API page.
        // Full media files are never explicitly downloaded by this prefetch path.
        FeedPlayer.prebufferPage(ctx, posts, pageSize = 10)
    }

    /**
     * Warm the next rows' media before they are bound, with the exact same Glide request
     * (model, size, transformation) that bind() uses, so the row finds its bitmap in the
     * memory cache and draws on its first frame instead of flashing a placeholder.
     * Carousels are only downloaded to the disk cache because their page size is decided
     * by the ViewPager at layout time. Positions are local to this adapter.
     */
    private var lastPreloadedUntil = -1

    fun preloadAhead(fromPosition: Int, count: Int = 3) {
        val ctx = appContext ?: return
        val list = differ.currentList
        if (list.isEmpty()) return
        val start = fromPosition.coerceAtLeast(0)
        val endExclusive = (start + count).coerceAtMost(list.size)
        // Rows up to lastPreloadedUntil were already requested; never queue them twice.
        if (endExclusive - 1 <= lastPreloadedUntil) return
        val screenWidth = ctx.resources.displayMetrics.widthPixels
        for (i in maxOf(start, lastPreloadedUntil + 1) until endExclusive) {
            val post = list[i]
            val height = mediaHeightOf(post, screenWidth)
            val mediaUrls = getMediaUrls(post)
            when {
                post.asset_type?.uppercase() == "V" -> {
                    val previewUrl = thumbnailUrlOf(post) ?: continue
                    videoCoverRequest(Glide.with(ctx), previewUrl, screenWidth, height).preload()
                }
                mediaUrls.size > 1 -> mediaUrls.take(2).forEach { raw ->
                    val url = normalizeMediaUrl(raw) ?: return@forEach
                    Glide.with(ctx).downloadOnly().load(url).priority(Priority.LOW).preload()
                }
                else -> singleImageRequest(Glide.with(ctx), post, mediaUrls, screenWidth, height)
                    ?.priority(Priority.LOW)
                    ?.preload()
            }
        }
        lastPreloadedUntil = maxOf(lastPreloadedUntil, endExclusive - 1)
    }

    /** Height of the media box for a post; the same value bind() and preloading use. */
    private fun mediaHeightOf(post: Post, width: Int): Int = when (post.post_height_size) {
        1 -> width
        2 -> width * 5 / 4
        3 -> width * 4 / 3
        4 -> width * 3 / 4
        else -> width
    }

    private fun videoCoverRequest(
        glide: com.bumptech.glide.RequestManager,
        previewUrl: Any,
        screenWidth: Int,
        mediaHeight: Int,
    ) = glide.load(previewUrl)
        .override(screenWidth.coerceAtMost(1440), mediaHeight.coerceAtLeast(1))
        .diskCacheStrategy(DiskCacheStrategy.ALL)
        .dontAnimate()
        .centerCrop()

    private fun singleImageRequest(
        glide: com.bumptech.glide.RequestManager,
        post: Post,
        mediaUrls: List<String>,
        screenWidth: Int,
        mediaHeight: Int,
    ): com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable>? {
        val rawImgUrl = mediaUrls.firstOrNull() ?: post.thumbnail ?: post.asset_url
        val imgUrl = normalizeMediaUrl(rawImgUrl) ?: return null
        val previewUrl = thumbnailUrlOf(post)
        val fullRequest = glide
            .load(imgUrl)
            .override(screenWidth.coerceAtMost(1440), mediaHeight.coerceAtMost(1800))
            .error(R.drawable.app_logo)
            .priority(Priority.HIGH)
            .diskCacheStrategy(DiskCacheStrategy.ALL)
            .fitCenter()
        return if (!previewUrl.isNullOrBlank() && previewUrl != imgUrl) {
            fullRequest.thumbnail(
                glide
                    .load(previewUrl)
                    .override(screenWidth.coerceAtMost(720), mediaHeight.coerceAtMost(900))
                    .diskCacheStrategy(DiskCacheStrategy.DATA)
                    .priority(Priority.IMMEDIATE)
                    .dontAnimate()
            )
        } else {
            fullRequest.dontAnimate()
        }
    }

    private fun normalizeMediaUrl(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (value.startsWith("http://") || value.startsWith("https://")) value else "https://$value"
    }

    private fun thumbnailUrlOf(post: Post, index: Int = 0): String? {
        val mediaThumbnail = post.media
            ?.sortedBy { it.sort_order ?: 0 }
            ?.getOrNull(index)
            ?.thumbnail_url
        return normalizeMediaUrl(mediaThumbnail ?: post.thumbnail)
    }
    private val videoPositions = HashMap<String, Long>()
    private val carouselPages = HashMap<String, Int>()
    // One page pool shared by every feed carousel so pages are reused, not re-created, while scrolling.
    private val carouselPagePool = RecyclerView.RecycledViewPool().apply { setMaxRecycledViews(0, 12) }
    private val expandedCaptions = HashSet<String>()

    private var cachedUsername: String? = null
    private fun myUsername(ctx: Context): String? {
        if (cachedUsername == null) {
            cachedUsername = Preferences.getCustomModelPreference<LoginResponse>(
                ctx, LOGIN_DATA
            )?.payload?.username
        }
        return cachedUsername
    }

    /**
     * Prefer the server-generated HLS playback URL. Empty strings must not block
     * fallback to media-level playback_url or the original asset URL.
     */
    private fun videoUrlOf(post: Post): String? = feedVideoUrlOf(post)

    companion object {
        private const val TYPE_POST = 0
        private const val TYPE_LOADING = 1
        /** Like/comment/follow state changed: update counters and buttons only, keep the media. */
        private const val PAYLOAD_STATE = "STATE_UPDATE"
        private const val PAYLOAD_STORY = "STORY_UPDATE"
        private const val AVATAR_PX = 120
    }

    init {
        setHasStableIds(true)
    }

    private var isLoadingFooter = false

    fun showLoadingFooter(show: Boolean) {
        if (isLoadingFooter != show) {
            isLoadingFooter = show
            if (show) notifyItemInserted(differ.currentList.size)
            else notifyItemRemoved(differ.currentList.size)
        }
    }

    private fun getMediaUrls(post: Post): List<String> {
        val fromMedia = post.media
            ?.sortedBy { it.sort_order ?: 0 }
            ?.mapNotNull { it.original_url }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        if (fromMedia.isNotEmpty()) return fromMedia

        return post.asset_url
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
    }

    private val differ = AsyncListDiffer(this, object : DiffUtil.ItemCallback<Post>() {
        override fun areItemsTheSame(old: Post, new: Post) = old.id == new.id
        override fun areContentsTheSame(old: Post, new: Post) =
            old.id == new.id &&
                    old.likesCount == new.likesCount &&
                    old.commentsCount == new.commentsCount &&
                    old.isLiked == new.isLiked &&
                    old.is_follow == new.is_follow

        // Same post, only counters/like/follow changed: rebind those views only, so a
        // refresh never reloads the image, resets the video cover or rebuilds the carousel.
        override fun getChangePayload(old: Post, new: Post): Any? =
            if (old.id == new.id && getMediaUrls(old) == getMediaUrls(new) &&
                old.asset_type == new.asset_type && old.caption == new.caption
            ) PAYLOAD_STATE else null
    })

    private val postsList: List<Post> get() = differ.currentList

    override fun getItemCount(): Int = differ.currentList.size + if (isLoadingFooter) 1 else 0

    override fun getItemViewType(position: Int): Int =
        if (isLoadingFooter && position == differ.currentList.size) TYPE_LOADING else TYPE_POST

    override fun getItemId(position: Int): Long {
        if (getItemViewType(position) == TYPE_LOADING) return -9999L
        return postsList.getOrNull(position)?.id?.toLong() ?: position.toLong()
    }

    enum class PostClickAction {
        LIKE, UNLIKE, OPTIONS_MENU, SHARE, COMMENT, POST_BODY,
        POST_PROFILE, POST_FOLLOW, POST_UNFOLLOW, GIFT,
        POST_PROFILE_NAME, TOWARDS_STORY, VIDEO_CLICK
    }

    var currentViewHolder: PostViewHolder? = null

    interface PostActionListener {
        fun onPostAction(post: Post, action: PostClickAction, position: Int, view: View)
    }

    private val my_storiesList: MutableList<MyStory> = mutableListOf()
    private val storiesList: MutableList<Story> = mutableListOf()

    fun getMyStoriesList(): List<MyStory> = my_storiesList.toList()
    fun getStoriesList(): List<Story> = storiesList.toList()

    fun setPosts(newPosts: List<Post>, my_story: List<MyStory>, stories_List: List<Story>) {
        isLoadingFooter = false
        my_storiesList.clear()
        storiesList.clear()
        my_storiesList.addAll(my_story)
        storiesList.addAll(stories_List)
        val uniquePosts = newPosts.distinctBy { it.id }
        lastPreloadedUntil = -1
        differ.submitList(uniquePosts) { preloadAhead(0, 3) }
        prebufferFirstVideo(uniquePosts)
    }

    fun addPosts(morePosts: List<Post>, my_story: List<MyStory>, stories_List: List<Story>) {
        isLoadingFooter = false
        val existingIds = differ.currentList.mapNotNull { it.id }.toHashSet()
        val uniqueMorePosts = morePosts.filter { post ->
            post.id == null || existingIds.add(post.id)
        }
        val merged = differ.currentList.toMutableList().apply { addAll(uniqueMorePosts) }
        my_storiesList.addAll(my_story)
        storiesList.addAll(stories_List)
        differ.submitList(merged)
        prebufferFirstVideo(uniqueMorePosts)
    }

    fun updateStories(newStories: List<Story>) {
        storiesList.clear()
        storiesList.addAll(newStories)
        val usersWithStory = storiesList.mapTo(HashSet()) { it.user_id }
        differ.currentList.forEachIndexed { index, post ->
            if (post.user_id in usersWithStory) notifyItemChanged(index, PAYLOAD_STORY)
        }
    }

    fun clearList() { differ.submitList(emptyList()) }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return if (viewType == TYPE_LOADING) {
            val density = parent.context.resources.displayMetrics.density
            val frame = android.widget.FrameLayout(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (64f * density).toInt()
                )
            }
            val spinner = CustomRefreshHeader(parent.context).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    (48f * density).toInt(),
                    (48f * density).toInt(),
                    android.view.Gravity.CENTER
                )
                startFooterLoading()
            }
            frame.addView(spinner)
            LoadingViewHolder(frame, spinner)
        } else {
            val binding = AdapterNewUserPostBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            PostViewHolder(binding)
        }
    }
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is PostViewHolder && position < postsList.size) holder.bind(postsList[position])
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (holder is PostViewHolder && position < postsList.size) {
            val post = postsList[position]
            if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_STORY || it == PAYLOAD_STATE }) {
                if (PAYLOAD_STORY in payloads) holder.updateStoryUI(post)
                if (PAYLOAD_STATE in payloads) holder.bindState(post)
            } else {
                holder.bind(post)
            }
        }
    }

    class LoadingViewHolder(view: View, val spinner: CustomRefreshHeader) : RecyclerView.ViewHolder(view)

    fun updateFollow(position: Int, isAlreadyFollowed: Int) {
        if (position !in postsList.indices) return
        postsList[position].is_follow = isAlreadyFollowed
        notifyItemChanged(position, PAYLOAD_STATE)
    }

    fun updateCover(position: Int, isCover: String) {
        if (position !in postsList.indices) return
        postsList[position].is_cover = isCover
        notifyItemChanged(position, PAYLOAD_STATE)
    }

    fun updateCommentCount(position: Int) {
        if (position in postsList.indices) {
            postsList[position].commentsCount = postsList[position].commentsCount?.plus(1)
            notifyItemChanged(position, PAYLOAD_STATE)
        }
    }

    fun Int.toPx(context: Context): Int =
        (this * context.resources.displayMetrics.density).toInt()

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is PostViewHolder) holder.pauseVideo()
        super.onViewRecycled(holder)
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        super.onViewAttachedToWindow(holder)
        if (holder is LoadingViewHolder) holder.spinner.startFooterLoading()
        if (holder is PostViewHolder) {
            holder.applyMute()
            // Transient detach/reattach (layout pass, item animation, diff) — pick up where we left off
            if (FeedPlayer.owner === holder) holder.resumeVideo()
        }
    }

    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        if (holder is LoadingViewHolder) holder.spinner.stopFooterLoading()
        if (holder is PostViewHolder) holder.pauseVideo()
        super.onViewDetachedFromWindow(holder)
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        appContext = recyclerView.context.applicationContext
        isVideoMuted = UserDataManager.isHomeVideoMute(recyclerView.context)
        recyclerView.setItemViewCacheSize(4)
        FeedPlayer.warmUp(recyclerView.context)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        releaseSharedPlayer()
        super.onDetachedFromRecyclerView(recyclerView)
    }

    fun releaseSharedPlayer() {
        val owner = FeedPlayer.owner
        if (owner != null && (owner === currentViewHolder || owner.ownerAdapter === this)) {
            // Detach only this adapter's row. The player pool/cache is application-owned
            // and may already have been handed to Reels or Stories. Checking the owning
            // adapter (not only currentViewHolder) makes sure the static FeedPlayer.owner never
            // keeps a detached ViewHolder, and with it this adapter and its Fragment (HH-021).
            owner.detachPlayer(false)
        }
    }

    inner class PostViewHolder(private val binding: AdapterNewUserPostBinding) :
        RecyclerView.ViewHolder(binding.root) {
        /** The adapter that created this holder; used to clear FeedPlayer.owner on detach (HH-021). */
        internal val ownerAdapter: PostsAdapter get() = this@PostsAdapter

        private var shownMuteIcon: Boolean? = null

        private fun updateMuteIcon() {
            if (shownMuteIcon == isVideoMuted) return
            shownMuteIcon = isVideoMuted
            binding.videoMuteButton.setImageResource(
                if (isVideoMuted) R.drawable.mute_icon else R.drawable.un_mute_icon
            )
        }

        fun applyMute() {
            if (FeedPlayer.owner === this) {
                val v = if (isVideoMuted) 0f else 1f
                FeedPlayer.peek()?.let { if (it.volume != v) it.volume = v }
            }
            updateMuteIcon()
        }

        init {
            binding.userImage.setOnClickListener {
                val post = postsList.getOrNull(adapterPosition) ?: return@setOnClickListener
                val user = Preferences.getCustomModelPreference<LoginResponse>(
                    binding.root.context, LOGIN_DATA
                )?.payload?.username
                if (post.creatorDetail?.username == user) {
                    actionListener?.onPostAction(post, PostClickAction.POST_PROFILE, adapterPosition, binding.userImage)
                } else if (post.creatorDetail?.isStoryUploaded == 1) {
                    actionListener?.onPostAction(post, PostClickAction.TOWARDS_STORY, adapterPosition, binding.userImage)
                } else {
                    actionListener?.onPostAction(post, PostClickAction.POST_PROFILE, adapterPosition, binding.userImage)
                }
            }
            binding.userName.setOnClickListener {
                val post = postsList.getOrNull(adapterPosition) ?: return@setOnClickListener
                actionListener?.onPostAction(post, PostClickAction.POST_PROFILE, adapterPosition, binding.userImage)
            }

            binding.likeImage.setOnClickListener { handleLikeClick(binding.likeImage) }
            binding.btnLike.setOnClickListener { handleLikeClick(binding.likeImage) }

            val singleImageGestureDetector = android.view.GestureDetector(
                binding.root.context,
                object : android.view.GestureDetector.SimpleOnGestureListener() {
                    override fun onDown(e: android.view.MotionEvent): Boolean = true
                    override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                        toggleDoubleTapLike(e.x, e.y)
                        return true
                    }
                    override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                        val position = bindingAdapterPosition
                        if (position == RecyclerView.NO_POSITION) return true
                        val post = postsList.getOrNull(position) ?: return true
                        if (post.asset_type?.uppercase() == "V") {
                            actionListener?.onPostAction(post, PostClickAction.VIDEO_CLICK, position, binding.postVideo)
                        } else {
                            binding.postImage.performClick()
                        }
                        return true
                    }
                }
            )

            binding.postImage.isClickable = true
            binding.postImage.isFocusable = true
            binding.postImage.setOnTouchListener { _, event -> singleImageGestureDetector.onTouchEvent(event) }
            binding.postVideo.setOnTouchListener { _, event -> singleImageGestureDetector.onTouchEvent(event) }

            binding.commentImage.setOnClickListener {
                val post = postsList.getOrNull(adapterPosition) ?: return@setOnClickListener
                RTVariable.POST_ID = post.id.toString()
                RTVariable.COMMENT_FROM = false
                actionListener?.onPostAction(post, PostClickAction.COMMENT, adapterPosition, binding.commentImage)
            }
            binding.btnComment.setOnClickListener {
                val post = postsList.getOrNull(adapterPosition) ?: return@setOnClickListener
                RTVariable.POST_ID = post.id.toString()
                RTVariable.COMMENT_FROM = false
                actionListener?.onPostAction(post, PostClickAction.COMMENT, adapterPosition, binding.commentImage)
            }
            binding.shareImage.setOnClickListener {
                val post = postsList.getOrNull(adapterPosition) ?: return@setOnClickListener
                actionListener?.onPostAction(post, PostClickAction.SHARE, adapterPosition, binding.shareImage)
            }

            val followClickListener = View.OnClickListener {
                val post = postsList.getOrNull(adapterPosition) ?: return@OnClickListener
                if (post.is_follow != 1) {
                    actionListener?.onPostAction(post, PostClickAction.POST_FOLLOW, adapterPosition, binding.sideOptions)
                } else {
                    actionListener?.onPostAction(post, PostClickAction.POST_UNFOLLOW, adapterPosition, binding.sideOptions)
                }
            }
            binding.followButtonImage.setOnClickListener(followClickListener)
            binding.followButtonLayout.setOnClickListener(followClickListener)

            binding.sideOptions.setOnClickListener {
                val post = postsList.getOrNull(adapterPosition) ?: return@setOnClickListener
                actionListener?.onPostAction(post, PostClickAction.OPTIONS_MENU, adapterPosition, binding.sideOptions)
            }
            binding.giftImage.setOnClickListener {
                val post = postsList.getOrNull(adapterPosition) ?: return@setOnClickListener
                actionListener?.onPostAction(post, PostClickAction.GIFT, adapterPosition, binding.sideOptions)
            }

            binding.videoMuteButton.setOnClickListener {
                isVideoMuted = !isVideoMuted
                appContext?.let { UserDataManager.setHomeVideoMute(it, isVideoMuted) }
                FeedPlayer.peek()?.volume = if (isVideoMuted) 0f else 1f
                val rv = binding.root.parent as? RecyclerView ?: return@setOnClickListener
                for (i in 0 until rv.childCount) {
                    val vh = rv.getChildViewHolder(rv.getChildAt(i))
                    if (vh is PostViewHolder) vh.applyMute()
                }
            }
        }

        private fun handleLikeClick(likeView: View) {
            val post = postsList.getOrNull(adapterPosition) ?: return
            val currentIdx = binding.postViewPager.currentItem
            val urls = getMediaUrls(post)
            post.selectedImageIndex = if (urls.size > 1) currentIdx else 0
            post.selectedImageUrl = if (urls.size > 1) urls.getOrNull(currentIdx) else urls.firstOrNull()
            val action = if (post.isLiked == 1) PostClickAction.UNLIKE else PostClickAction.LIKE
            if (post.isLiked == 1) {
                post.isLiked = 2
                post.likesCount?.let {
                    post.likesCount = it - 1
                    binding.likesCount.text = RTVariable.formatCount(it - 1)
                }
                LikeButtonSparkleHelper.animateUnlike(binding.likeImage)
            } else {
                post.isLiked = 1
                post.likesCount?.let {
                    post.likesCount = it + 1
                    binding.likesCount.text = RTVariable.formatCount(it + 1)
                }
                LikeButtonSparkleHelper.animateLike(binding.likeImage, binding.likeSparkleView)
                showDoubleTapHeart()
            }
            actionListener?.onPostAction(post, action, adapterPosition, likeView)
        }

        private var boundPost: Post? = null
        private var carouselKey: String? = null
        private var activePostId: String? = null

        private val playerListener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_BUFFERING) showBufferingUI() else hideBufferingUI()
            }
            override fun onRenderedFirstFrame() {
                binding.postVideo.alpha = 1f
                binding.postImage.animate().cancel()
                if (binding.postImage.isVisible) {
                    binding.postImage.animate()
                        .alpha(0f)
                        .setDuration(120L)
                        .withEndAction {
                            binding.postImage.visibility = View.GONE
                            binding.postImage.alpha = 1f
                        }
                        .start()
                } else {
                    binding.postImage.visibility = View.GONE
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                hideBufferingUI()
            }
        }

        private fun isContextAlive(): Boolean {
            var ctx: Context? = binding.root.context
            while (ctx is ContextWrapper) {
                if (ctx is Activity) return !ctx.isDestroyed && !ctx.isFinishing
                ctx = ctx.baseContext
            }
            return true
        }

        private fun setupVideo(post: Post) {
            boundPost = post
            val playingThis = FeedPlayer.owner === this && activePostId == post.id.toString()
            if (!playingThis) showThumbnail(post)
            binding.videoMuteButton.visibility = View.VISIBLE
            updateMuteIcon()
        }

        // Keep a real cover visible until Media3 has rendered the first video frame.
        // This avoids the black PlayerView shutter during scroll / player hand-off.
        private fun showThumbnail(post: Post) {
            binding.postVideo.setKeepContentOnPlayerReset(true)
            binding.postVideo.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
            binding.postVideo.alpha = 0f

            binding.postImage.animate().cancel()
            Glide.with(binding.root).clear(binding.postImage)
            binding.postImage.alpha = 1f
            binding.postImage.visibility = View.VISIBLE

            // Same size as preloadAhead() so the cover comes from the memory cache.
            // (The container height of a recycled row may still be the previous post's.)
            val screenWidth = binding.root.context.resources.displayMetrics.widthPixels
            videoCoverRequest(
                Glide.with(binding.root),
                thumbnailUrlOf(post) ?: R.drawable.app_logo,
                screenWidth,
                mediaHeightOf(post, screenWidth)
            )
                .placeholder(R.drawable.app_logo)
                .error(R.drawable.app_logo)
                .into(binding.postImage)
        }

        fun playVideo() {
            if (FeedPlayer.owner === this) FeedPlayer.peek()?.play()
        }

        fun resumeVideo() {
            val post = getPost() ?: return
            if (post.asset_type?.uppercase() != "V") return
            val url = videoUrlOf(post) ?: return
            val id = post.id.toString()

            if (FeedPlayer.owner === this && activePostId == id) {
                applyMute()
                FeedPlayer.peek()?.play()
                return
            }

            // 1) hand off from the previous row (pauses its player; its media stays buffered)
            FeedPlayer.owner?.giveUpPlayer()

            // 2) get a player that already has this URL buffered, or load it now
            val player = FeedPlayer.acquire(binding.root.context, url, videoPositions[id] ?: 0L)

            FeedPlayer.owner = this
            currentViewHolder = this
            activePostId = id
            boundPost = post

            player.removeListener(playerListener)
            player.addListener(playerListener)
            binding.postVideo.player = player

            applyMute()
            player.play()
            preloadNext()
        }

        fun pauseVideo() {
            if (FeedPlayer.owner !== this) return
            FeedPlayer.peek()?.let { p ->
                activePostId?.let { videoPositions[it] = 0L }
                p.pause()
                p.seekTo(0L)
            }
        }

        fun giveUpPlayer(restoreThumb: Boolean = true) {
            if (FeedPlayer.owner !== this) return
            FeedPlayer.peek()?.let { p ->
                activePostId?.let { videoPositions[it] = 0L }
                p.pause()
                p.seekTo(0L)
                p.removeListener(playerListener)
            }
            binding.postVideo.setKeepContentOnPlayerReset(true)
            binding.postVideo.player = null
            FeedPlayer.owner = null
            if (currentViewHolder === this) currentViewHolder = null
            activePostId = null
            hideBufferingUI()
            if (restoreThumb) boundPost?.let { showThumbnail(it) }
        }

        fun detachPlayer(restoreThumb: Boolean = true) {
            if (FeedPlayer.owner !== this) { hideBufferingUI(); return }
            FeedPlayer.peek()?.let { p ->
                activePostId?.let { videoPositions[it] = p.currentPosition }
                p.removeListener(playerListener)
            }
            FeedPlayer.resetActive()
            binding.postVideo.player = null
            FeedPlayer.owner = null
            if (currentViewHolder === this) currentViewHolder = null
            activePostId = null
            hideBufferingUI()
            if (restoreThumb) boundPost?.let { showThumbnail(it) }
        }

        /** Detach this Home surface without clearing the active slot's prepared media. */
        fun detachForHandoff() {
            if (FeedPlayer.owner !== this) return
            FeedPlayer.peek()?.let { player ->
                activePostId?.let { videoPositions[it] = player.currentPosition }
                player.playWhenReady = false
                player.pause()
                player.removeListener(playerListener)
            }
            binding.postVideo.player = null
            FeedPlayer.owner = null
            if (currentViewHolder === this) currentViewHolder = null
            activePostId = null
            hideBufferingUI()
        }


        private fun preloadNext() {
            val start = bindingAdapterPosition
            if (start == RecyclerView.NO_POSITION) return
            val ctx = binding.root.context
            FeedPlayer.prebufferPage(
                ctx,
                postsList.drop(start + 1).take(4),
                pageSize = 4
            )
        }

        private var loaderShown = false
        private var loaderPending = false
        private val showLoaderRunnable = Runnable { displayLoader() }

        private fun showBufferingUI() {
            if (loaderShown || loaderPending) return
            loaderPending = true
            binding.videoLoader.postDelayed(showLoaderRunnable, 400)
        }

        private fun displayLoader() {
            loaderPending = false
            loaderShown = false
            binding.videoLoader.visibility = View.GONE
        }

        private fun hideBufferingUI() {
            binding.videoLoader.removeCallbacks(showLoaderRunnable)
            loaderPending = false
            loaderShown = false
            binding.videoLoader.visibility = View.GONE
            if (isContextAlive()) Glide.with(binding.root).clear(binding.videoLoader)
        }

        fun releasePlayer() {
            giveUpPlayer(restoreThumb = binding.root.isAttachedToWindow)
        }

        fun getPost(): Post? = postsList.getOrNull(bindingAdapterPosition)

        fun toggleDoubleTapLike(tapX: Float = -1f, tapY: Float = -1f) {
            val post = postsList.getOrNull(adapterPosition) ?: return
            val currentIdx = binding.postViewPager.currentItem
            val urls = getMediaUrls(post)
            post.selectedImageIndex = if (urls.size > 1) currentIdx else 0
            post.selectedImageUrl = if (urls.size > 1) urls.getOrNull(currentIdx) else urls.firstOrNull()

            if (post.isLiked == 1) {
                showDoubleTapHeart(tapX, tapY)
            } else {
                post.isLiked = 1
                post.likesCount?.let {
                    post.likesCount = it + 1
                    binding.likesCount.text = RTVariable.formatCount(it + 1)
                }
                LikeButtonSparkleHelper.animateLike(binding.likeImage, binding.likeSparkleView)
                actionListener?.onPostAction(post, PostClickAction.LIKE, adapterPosition, binding.likeImage)
                showDoubleTapHeart(tapX, tapY)
            }
        }

        fun bind(post: Post) {
            com.app.hihlo.utils.ViewCountHelper.markPostSeen(binding.root.context, post.id, post.user_id)
            // Post changed under the same holder -> reset the player
            if (FeedPlayer.owner === this && activePostId != post.id.toString()) {
                detachPlayer(false)
            }
            with(binding) {
                captionContainer.visibility = View.GONE
                post.creatorDetail?.let {
                    userName.text = it.name
                    val timeStr = TimeUtils.getRelativeTime(post.created_at)
                    val locStr = "${it.city}, ${it.country}".trim().removePrefix(", ").removeSuffix(", ")
                    if (locStr.isNotEmpty() && locStr != "null, null" && locStr != "null") {
                        locationIcon.visibility = View.VISIBLE
                        userLocation.visibility = View.VISIBLE
                        userLocation.text = locStr
                    } else {
                        locationIcon.visibility = View.GONE
                        userLocation.visibility = View.GONE
                    }
                    if (timeStr.isNotEmpty()) {
                        timeIcon.visibility = View.VISIBLE
                        postTime.visibility = View.VISIBLE
                        postTime.text = timeStr
                    } else {
                        timeIcon.visibility = View.GONE
                        postTime.visibility = View.GONE
                    }
                    verifiedNameTick.isVisible = it.is_creator == 1
                }
                bindFollow(post)
                when (post.creatorDetail?.user_live_status) {
                    "1" -> onlineStatusImage.setImageResource(R.drawable.online_status_green)
                    "2", "3" -> onlineStatusImage.setImageResource(R.drawable.offline_status_red)
                }
                Glide.with(root.context)
                    .load(post.creatorDetail?.profile_image)
                    .override(AVATAR_PX, AVATAR_PX)
                    .placeholder(R.drawable.profile_placeholder)
                    .error(R.drawable.profile_placeholder)
                    .priority(Priority.LOW)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(userImage)

                val width = root.context.resources.displayMetrics.widthPixels
                val calculatedHeight = mediaHeightOf(post, width)
                val mediaLp = postMediaContainer.layoutParams
                if (mediaLp.height != calculatedHeight) {
                    mediaLp.height = calculatedHeight
                    postMediaContainer.layoutParams = mediaLp
                }

                val assetType = post.asset_type?.uppercase()
                val mediaUrls = getMediaUrls(post)
                if (assetType == "V") {
                    postImage.visibility = View.GONE
                    postViewPager.visibility = View.GONE
                    postImageCounter.visibility = View.GONE
                    postDotIndicator.visibility = View.GONE
                    carouselKey = null
                    postVideo.visibility = View.VISIBLE
                    videoMuteButton.visibility = View.VISIBLE
                    setupVideo(post)
                } else {
                    postVideo.visibility = View.GONE
                    videoMuteButton.visibility = View.GONE
                    if (mediaUrls.size > 1) {
                        postImage.visibility = View.GONE
                        postViewPager.visibility = View.VISIBLE
                        postViewPager.offscreenPageLimit = 1
                        postImageCounter.visibility = View.VISIBLE
                        postDotIndicator.visibility = View.VISIBLE

                        val postKey = post.id.toString()
                        val newCarouselKey = "$postKey|${mediaUrls.hashCode()}"
                        // Rebinding the same post (like, follow, comment count) must not rebuild
                        // the carousel: replacing the adapter re-inflates every page, reloads the
                        // images and makes the row flicker and jump while the user is swiping.
                        if (carouselKey != newCarouselKey || postViewPager.adapter == null) {
                            carouselKey = newCarouselKey
                            (postViewPager.getChildAt(0) as? RecyclerView)?.apply {
                                setRecycledViewPool(carouselPagePool)
                                // Swiping pages must never trigger a layout pass of the feed row.
                                setHasFixedSize(true)
                                itemAnimator = null
                            }

                            val carouselAdapter = FeedCarouselAdapter(mediaUrls) { tapX, tapY ->
                                toggleDoubleTapLike(tapX, tapY)
                            }

                            val oldCallback = postViewPager.getTag(com.app.hihlo.R.id.postViewPager) as? androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback
                            if (oldCallback != null) postViewPager.unregisterOnPageChangeCallback(oldCallback)

                            val savedPage = (carouselPages[postKey] ?: 0).coerceIn(0, mediaUrls.size - 1)

                            postViewPager.adapter = carouselAdapter
                            postViewPager.setCurrentItem(savedPage, false)
                            postImageCounter.text = "${savedPage + 1}/${mediaUrls.size}"
                            postDotIndicator.attachToPager(postViewPager)

                            val newCallback = object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
                                override fun onPageSelected(p: Int) {
                                    carouselPages[postKey] = p
                                    postImageCounter.text = "${p + 1}/${mediaUrls.size}"
                                }
                            }
                            postViewPager.registerOnPageChangeCallback(newCallback)
                            postViewPager.setTag(com.app.hihlo.R.id.postViewPager, newCallback)
                        }
                    } else {
                        carouselKey = null
                        postViewPager.visibility = View.GONE
                        postImageCounter.visibility = View.GONE
                        postDotIndicator.visibility = View.GONE
                        postImage.visibility = View.VISIBLE

                        val request = singleImageRequest(
                            Glide.with(root.context), post, mediaUrls, width, calculatedHeight
                        )
                        if (request != null) {
                            request.into(postImage)
                        } else {
                            Glide.with(root.context).clear(postImage)
                            postImage.setImageResource(R.drawable.app_logo)
                        }
                    }
                }

                val story = storiesList.find { it.user_id == post.user_id }
                userImageCardView.background =
                    if (post.creatorDetail?.isStoryUploaded == 1) {
                        userImageCardView.setPadding(4.toPx(root.context), 4.toPx(root.context), 4.toPx(root.context), 4.toPx(root.context))
                        if (story != null && story.is_seen == 0) root.context.resources.getDrawable(R.drawable.gredient_circle, null)
                        else root.context.resources.getDrawable(R.drawable.gredient_circle_black, null)
                    } else {
                        userImageCardView.setPadding(0, 0, 0, 0)
                        root.context.resources.getDrawable(R.drawable.gredient_circle_transparent, null)
                    }
                bindCounters(post)

                if (!post.caption?.trim().isNullOrEmpty()) {
                    val fullText = post.caption
                    binding.captionCollapsed.text = fullText
                    binding.captionCollapsed.maxLines = 1
                    binding.captionCollapsed.ellipsize = TextUtils.TruncateAt.END
                    binding.captionCollapsed.visibility = View.VISIBLE
                    binding.captionExpanded.visibility = View.GONE
                    binding.moreLessText.visibility = View.GONE
                    binding.moreLessText.text = "More"
                    binding.captionContainer.visibility = View.VISIBLE
                    binding.captionCollapsed.post {
                        val layout = binding.captionCollapsed.layout
                        if (layout != null) {
                            val isTruncated = layout.lineCount > 1 ||
                                    (layout.lineCount == 1 && layout.getEllipsisCount(0) > 0)
                            binding.moreLessText.visibility = if (isTruncated) View.VISIBLE else View.GONE
                        }
                    }
                    binding.moreLessText.setOnClickListener {
                        expandedCaptions.add(post.id.toString())
                        binding.captionCollapsed.visibility = View.GONE
                        binding.moreLessText.visibility = View.GONE
                        binding.captionExpanded.visibility = View.VISIBLE
                        val spannable = SpannableStringBuilder(fullText)
                        spannable.append(" Less")
                        val typeface = ResourcesCompat.getFont(binding.root.context, R.font.manrope_bold)
                        typeface?.let {
                            spannable.setSpan(CustomTypefaceSpan(it), fullText.length, spannable.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                        val clickableSpan = object : ClickableSpan() {
                            override fun onClick(widget: View) {
                                expandedCaptions.remove(post.id.toString())
                                binding.captionExpanded.visibility = View.GONE
                                binding.captionCollapsed.visibility = View.VISIBLE
                                binding.moreLessText.visibility = View.VISIBLE
                            }
                            override fun updateDrawState(ds: TextPaint) {
                                super.updateDrawState(ds)
                                ds.isUnderlineText = false
                                ds.color = binding.root.context.getColor(R.color.theme)
                                ds.bgColor = 0
                            }
                        }
                        spannable.setSpan(clickableSpan, fullText.length, spannable.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        binding.captionExpanded.text = spannable
                        binding.captionExpanded.movementMethod = LinkMovementMethod.getInstance()
                    }
                    binding.captionExpanded.setOnClickListener {
                        expandedCaptions.remove(post.id.toString())
                        binding.captionExpanded.visibility = View.GONE
                        binding.captionCollapsed.visibility = View.VISIBLE
                        binding.moreLessText.visibility = View.VISIBLE
                    }
                    if (expandedCaptions.contains(post.id.toString())) {
                        binding.captionCollapsed.post { binding.moreLessText.performClick() }
                    }
                } else {
                    binding.captionCollapsed.text = ""
                    binding.captionExpanded.text = ""
                    binding.moreLessText.visibility = View.GONE
                    binding.captionContainer.visibility = View.GONE
                }
            }
        }

        /** Partial rebind for like/comment/follow changes; leaves media and caption alone. */
        fun bindState(post: Post) {
            bindFollow(post)
            bindCounters(post)
        }

        private fun bindFollow(post: Post) = with(binding) {
            val user = myUsername(root.context)
            if (post.creatorDetail?.username == user) {
                followButtonLayout.isVisible = false
            } else {
                followButtonImage.setImageResource(
                    if (post.is_follow != 1) R.drawable.ic_follow_user else R.drawable.ic_following_user
                )
                followButtonLayout.isVisible = true
            }
            giftImage.isVisible = post.creatorDetail?.username != user
        }

        private fun bindCounters(post: Post) = with(binding) {
            likesCount.text = RTVariable.formatCount(post.likesCount ?: 0)
            commentsCount.text = RTVariable.formatCount(post.commentsCount ?: 0)
            likeImage.setImageResource(
                if (post.isLiked == 1) R.drawable.ic_heart_filled_pink else R.drawable.ic_heart_outline_white
            )
            likeImage.drawable?.mutate()?.alpha = 255
            likeImage.alpha = 1f
        }

        fun showDoubleTapHeart(tapX: Float = -1f, tapY: Float = -1f) {
            binding.likeAnimationView.playAt(
                if (tapX >= 0f) tapX else binding.likeAnimationView.width / 2f,
                if (tapY >= 0f) tapY else binding.likeAnimationView.height / 2f
            )
        }

        fun updateStoryUI(post: Post) {
            val context = binding.root.context
            val story = storiesList.find { it.user_id == post.user_id }
            binding.userImageCardView.background =
                if (post.creatorDetail?.isStoryUploaded == 1) {
                    binding.userImageCardView.setPadding(4.toPx(context), 4.toPx(context), 4.toPx(context), 4.toPx(context))
                    if (story != null && story.is_seen == 0) context.getDrawable(R.drawable.gredient_circle)
                    else context.getDrawable(R.drawable.gredient_circle_black)
                } else {
                    binding.userImageCardView.setPadding(0, 0, 0, 0)
                    context.getDrawable(R.drawable.gredient_circle_transparent)
                }
        }
    }

    class CustomTypefaceSpan(private val typeface: Typeface) : MetricAffectingSpan() {
        override fun updateDrawState(tp: TextPaint) { apply(tp) }
        override fun updateMeasureState(tp: TextPaint) { apply(tp) }
        private fun apply(paint: TextPaint) {
            paint.typeface = typeface
            paint.flags = paint.flags or Paint.SUBPIXEL_TEXT_FLAG
        }
    }
}


@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object FeedPlayer {
    private const val CACHE_BYTES = 200L * 1024 * 1024

    private class Slot(val player: androidx.media3.exoplayer.ExoPlayer) {
        var url: String? = null
    }
    private var cacheFactory: androidx.media3.datasource.cache.CacheDataSource.Factory? = null
    @Volatile private var slots: List<Slot>? = null
    private var active: Slot? = null
    private val pagePrefetchQueue = java.util.ArrayDeque<String>()
    private var pagePrefetchGeneration = 0
    private var pagePrefetchListener: androidx.media3.common.Player.Listener? = null
    private var pagePrefetchSlot: Slot? = null
    private val executor by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }

    @Volatile var owner: PostsAdapter.PostViewHolder? = null

    fun peek(): androidx.media3.exoplayer.ExoPlayer? = active?.player

    fun warmUp(context: Context) {
        if (slots != null) return
        val app = context.applicationContext
        executor.execute {
            factory(app)
            android.os.Handler(android.os.Looper.getMainLooper()).post { ensureSlots(app) }
        }
    }

    @Synchronized
    private fun factory(context: Context): androidx.media3.datasource.cache.CacheDataSource.Factory {
        cacheFactory?.let { return it }
        return com.app.hihlo.utils.VideoCacheManager
            .buildCacheDataSource(context.applicationContext)
            .also { cacheFactory = it }
    }

    // Two players: one plays, the other pre-buffers the next video
    @Synchronized
    private fun ensureSlots(context: Context): List<Slot> {
        slots?.let { return it }
        val app = context.applicationContext
        val dataSourceFactory = factory(app)

        // Start on a low rendition, let ABR climb afterwards -> much faster first frame
        val bandwidthMeter = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(app)
            .setInitialBitrateEstimate(1_500_000L)
            .build()

        // Skip downloading every variant's playlist before starting
        val created = List(2) {
            val player = androidx.media3.exoplayer.ExoPlayer.Builder(app)
                .setBandwidthMeter(bandwidthMeter)
                .setMediaSourceFactory(
                    androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory)
                )
                .setLoadControl(
                    androidx.media3.exoplayer.DefaultLoadControl.Builder()
                        // start after 0.7s of data (was 2s) -> video begins almost immediately
                        .setBufferDurationsMs(2_500, 10_000, 700, 1_500)
                        // scrolling back to a video that just left the screen restarts instantly
                        .setBackBuffer(5_000, true)
                        .setPrioritizeTimeOverSizeThresholds(true)
                        .build()
                )
                .build()
            player.repeatMode = Player.REPEAT_MODE_ONE
            // Feed videos don't need more than ~720p; avoids huge segments on mobile data
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setMaxVideoBitrate(2_500_000)
                .build()
            Slot(player)
        }
        slots = created
        return created
    }

    private fun load(slot: Slot, url: String, startPositionMs: Long) {
        // HLS fetches media segments on demand. MP4 uses progressive reads and
        // byte-range requests whenever the S3/CDN origin supports them.
        val source = com.app.hihlo.utils.VideoStreamingSourceFactory.create(
            url = url,
            dataSourceFactory = cacheFactory
                ?: throw IllegalStateException("Video cache factory is not initialized")
        )
        slot.player.setMediaSource(source, startPositionMs)
        slot.player.prepare()
        slot.url = url
    }

    fun acquire(
        context: Context,
        url: String,
        startPositionMs: Long
    ): androidx.media3.exoplayer.ExoPlayer {
        val list = ensureSlots(context)
        val slot = list.firstOrNull { it.url == url }
            ?: list.firstOrNull { it !== active }
            ?: list[0]
        synchronized(this) {
            // If the user starts the video currently being prefetched, preserve its
            // cached bytes and release only that prefetch listener. Continue warming
            // the remaining page videos on the now-inactive player slot.
            if (pagePrefetchSlot === slot) {
                pagePrefetchListener?.let { listener -> slot.player.removeListener(listener) }
                pagePrefetchListener = null
                pagePrefetchSlot = null
            }
        }
        // Detach the previous surface before handing the shared player to another screen.
        owner?.detachForHandoff()
        val previousActive = active
        if (previousActive != null && previousActive !== slot) {
            previousActive.player.playWhenReady = false
            previousActive.player.pause()
        }
        slot.player.repeatMode = Player.REPEAT_MODE_ONE
        if (slot.url != url) load(slot, url, startPositionMs)
        active = slot
        // Ownership is assigned by the surface that receives this player.
        // Reels/Stories must not leave a stale Home ViewHolder as the owner.
        owner = null
        if (pagePrefetchQueue.isNotEmpty() && pagePrefetchListener == null) {
            prefetchNextPageVideo(context.applicationContext, pagePrefetchGeneration)
        }
        return slot.player
    }

    @Synchronized
    fun prebufferPage(context: Context, posts: List<Post>, pageSize: Int) {
        // Keep a short predictive window. Preparing an entire API page competes
        // with the foreground player for bandwidth, memory and decoder resources.
        val urls = posts.asSequence()
            .take(pageSize.coerceAtLeast(0))
            .filter { post ->
                val type = post.asset_type?.uppercase()
                type == "V" || (type == "H" &&
                    (post.playback_url?.isNotBlank() == true ||
                        post.media?.any { it.playback_url?.isNotBlank() == true } == true))
            }
            .mapNotNull(::feedVideoUrlOf)
            .distinct()
            .take(2)
            .toList()

        // Preserve an in-flight prefetch when it is still inside the new
        // two-item window; otherwise cancel only the inactive slot.
        val inFlightSlot = pagePrefetchSlot
        val inFlightUrl = inFlightSlot?.url
        if (inFlightSlot != null && inFlightUrl != null && inFlightUrl in urls) {
            pagePrefetchQueue.clear()
            urls.filter { url ->
                url != inFlightUrl && slots?.none { it.url == url } != false
            }.forEach { pagePrefetchQueue.addLast(it) }
            return
        }

        // Every viewport change replaces stale predictions. The active player
        // is never stopped or cleared by this prefetch operation.
        pagePrefetchGeneration++
        pagePrefetchListener?.let { listener ->
            pagePrefetchSlot?.player?.removeListener(listener)
        }
        pagePrefetchListener = null
        pagePrefetchSlot?.let { slot ->
            if (slot !== active) {
                slot.player.playWhenReady = false
                slot.player.stop()
                slot.player.clearMediaItems()
                slot.url = null
            }
        }
        pagePrefetchSlot = null
        pagePrefetchQueue.clear()

        urls.forEach { url ->
            val alreadyPrepared = slots?.any { it.url == url } == true
            if (!alreadyPrepared) pagePrefetchQueue.addLast(url)
        }
        if (pagePrefetchQueue.isEmpty()) return

        val appContext = context.applicationContext
        val generation = pagePrefetchGeneration
        // Initialize cache off-main; ExoPlayer instances are created on main.
        executor.execute {
            factory(appContext)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (generation == pagePrefetchGeneration) {
                    ensureSlots(appContext)
                    prefetchNextPageVideo(appContext, generation)
                }
            }
        }
    }

    private fun prefetchNextPageVideo(context: Context, generation: Int) {
        val nextUrl: String
        val slot: Slot
        synchronized(this) {
            if (generation != pagePrefetchGeneration ||
                pagePrefetchQueue.isEmpty() ||
                pagePrefetchListener != null
            ) return
            val list = ensureSlots(context)
            slot = list.firstOrNull { it !== active } ?: return
            nextUrl = pagePrefetchQueue.removeFirst()
            if (list.any { it.url == nextUrl }) {
                prefetchNextPageVideo(context, generation)
                return
            }
            pagePrefetchSlot = slot
            val listener = object : androidx.media3.common.Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState != Player.STATE_READY) return
                    slot.player.removeListener(this)
                    synchronized(this@FeedPlayer) {
                        if (pagePrefetchListener === this) {
                            pagePrefetchListener = null
                            pagePrefetchSlot = null
                        }
                    }
                    // Continue sequentially through the current API page. Each prepare
                    // caches only Media3's initial HLS segments / progressive byte ranges. 
                    prefetchNextPageVideo(context, generation)
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    slot.player.removeListener(this)
                    synchronized(this@FeedPlayer) {
                        if (pagePrefetchListener === this) {
                            pagePrefetchListener = null
                            pagePrefetchSlot = null
                        }
                    }
                    prefetchNextPageVideo(context, generation)
                }
            }
            pagePrefetchListener = listener
            slot.player.playWhenReady = false
            slot.player.repeatMode = Player.REPEAT_MODE_OFF
            slot.player.addListener(listener)
            load(slot, nextUrl, 0L)
        }
    }

    fun prebuffer(context: Context, url: String) {
        prebufferPage(context, listOf(Post(asset_type = "V", playback_url = url)), 1)
    }

    fun resetActive() {
        active?.let {
            it.player.stop()
            it.player.clearMediaItems()
            it.url = null
        }
    }

    @Synchronized
    fun release() {
        pagePrefetchGeneration++
        pagePrefetchListener?.let { listener ->
            pagePrefetchSlot?.player?.removeListener(listener)
        }
        pagePrefetchListener = null
        pagePrefetchSlot = null
        pagePrefetchQueue.clear()
        slots?.forEach { it.player.release() }
        slots = null
        active = null
        owner = null
    }

}
