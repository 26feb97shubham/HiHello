package com.app.hihlo.ui.HomeNew.adapter

import android.annotation.SuppressLint
import android.os.Build
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Color
import android.graphics.Typeface
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.view.Gravity
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.app.hihlo.R
import com.app.hihlo.databinding.AdapterStoriesRecyclerBinding
import com.app.hihlo.model.story_response.StoryUser
import com.app.hihlo.ui.HomeNew.view.StoryUploadRingView
import com.bumptech.glide.Glide

class StatusAdapter(
    private val list: MutableList<StoryUser>,
    private val getSelectedTheStory: (
        type: Int,
        item: StoryUser,
        position: Int,
        view: View
    ) -> Unit
) : RecyclerView.Adapter<StatusAdapter.ViewHolder>() {

    private var uploadProgress: Int? = null

    fun updateUploadProgress(progress: Int?) {
        uploadProgress = progress?.coerceIn(0, 100)
        notifyItemChanged(0)
    }

    inner class ViewHolder(val binding: AdapterStoriesRecyclerBinding) :
        RecyclerView.ViewHolder(binding.root) {
        val storyUploadRing = StoryUploadRingView(binding.root.context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val uploadDimOverlay = View(binding.root.context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0x77000000)
            }
            isVisible = false
            isClickable = false
            isFocusable = false
        }
        val uploadPercentLabel = TextView(binding.root.context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
            isVisible = false
            isClickable = false
            isFocusable = false
        }

        init {
            // The dim layer sits directly over the avatar; the progress ring and
            // percentage are drawn above it, centered on the profile picture.
            binding.storyUploadRingContainer.addView(uploadDimOverlay)
            binding.storyUploadRingContainer.addView(storyUploadRing)
            binding.storyUploadRingContainer.addView(uploadPercentLabel)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {

        val binding = AdapterStoriesRecyclerBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )

        return ViewHolder(binding)
    }

    override fun getItemCount(): Int = list.size

    @SuppressLint("UseCompatLoadingForDrawables")
    override fun onBindViewHolder(holder: ViewHolder, position: Int) {

        val item = list[position]
        val isUploading = position == 0 && uploadProgress != null

        // =========================================================
        // MY STORY
        // =========================================================
        if (position == 0) {

            holder.binding.plusBottomRight.isVisible = !isUploading && !item.isStoriesUploaded
            holder.binding.uploadLayout.isVisible = !isUploading
            holder.binding.storyUploadRingContainer.isVisible = isUploading
            if (isUploading) holder.storyUploadRing.setProgress(uploadProgress ?: 0)
            holder.binding.uploadText.text = if (isUploading) "Uploading..." else "Upload"
            holder.uploadDimOverlay.isVisible = isUploading
            holder.uploadPercentLabel.isVisible = isUploading
            holder.uploadPercentLabel.text = "Uploading\n${uploadProgress ?: 0}%"
            holder.uploadPercentLabel.contentDescription =
                if (isUploading) "Uploading ${uploadProgress ?: 0} percent" else null
            holder.binding.uploadIcon.isVisible = !isUploading
            holder.binding.uploadLayout.isEnabled = !isUploading
            holder.binding.uploadLayout.alpha = if (isUploading) 0.85f else 1f

            holder.binding.otherStoryCardview.isVisible = false

            holder.binding.myStoryGradient.isVisible = true

            holder.binding.name.visibility = View.INVISIBLE

            holder.binding.myStoryImageView.alpha = if (isUploading) 0.72f else 1f
            // Native GPU blur on Android 12+; the circular dim overlay above the
            // image keeps the upload state visually clear on Android 10/11 too.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                holder.binding.myStoryImageView.setRenderEffect(
                    if (isUploading) RenderEffect.createBlurEffect(
                        7f, 7f, Shader.TileMode.CLAMP
                    ) else null
                )
            } else {
                holder.binding.myStoryImageView.setRenderEffect(null)
            }

            Glide.with(holder.binding.root.context)
                .load(item.userDetail.profile_image)
                .placeholder(R.drawable.profile_placeholder)
                .error(R.drawable.profile_placeholder)
                .into(holder.binding.myStoryImageView)

            // MY STORY BORDER
            holder.binding.myStoryGradient.background =
                if (item.isStoriesUploaded && !isUploading) {

                    holder.binding.root.resources.getDrawable(
                        R.drawable.story_gradient_border,
                        null
                    )

                } else {

                    holder.binding.root.resources.getDrawable(
                        R.color.transparent,
                        null
                    )
                }

        }

        // =========================================================
        // OTHER USER STORIES
        // =========================================================
        else {

            holder.binding.plusBottomRight.isVisible = false
            holder.binding.uploadLayout.isVisible = false

            holder.binding.otherStoryCardview.isVisible = true

            holder.binding.myStoryGradient.isVisible = false

            holder.binding.name.visibility = View.VISIBLE
            holder.binding.name.text = item.userDetail.name

            Glide.with(holder.binding.root.context)
                .load(item.userDetail.profile_image)
                .placeholder(R.drawable.profile_placeholder)
                .error(R.drawable.profile_placeholder)
                .into(holder.binding.otherStoryImageview)

            // =====================================================
            // STORY SEEN CHECK
            // =====================================================

            // TRUE = ALL STORIES SEEN
            // FALSE = AT LEAST ONE STORY UNSEEN

            val isAllStoriesSeen =
                item.stories.all { story ->
                    story.is_seen == 1
                }

            Log.e(
                "IS_SEEN",
                "User: ${item.userDetail.name} | ALL_SEEN = $isAllStoriesSeen"
            )

            // =====================================================
            // BORDER SET
            // =====================================================

            holder.binding.otherStoryCardview.background =
                if (isAllStoriesSeen) {

                    // ALL STORIES SEEN -> GRAY BORDER
                    holder.binding.root.resources.getDrawable(
                        R.drawable.story_gray_border,
                        null
                    )

                } else {

                    // ANY STORY UNSEEN -> GRADIENT BORDER
                    holder.binding.root.resources.getDrawable(
                        R.drawable.story_gradient_border,
                        null
                    )
                }
        }

        // =========================================================
        // STORY CLICK
        // =========================================================
        holder.itemView.setOnClickListener {
            if (position == 0) {
                if (isUploading) return@setOnClickListener
                getSelectedTheStory(
                    if (item.isStoriesUploaded) 2 else 3,
                    item,
                    position,
                    holder.binding.root
                )
            } else {
                getSelectedTheStory(
                    2,
                    item,
                    position,
                    holder.binding.root
                )
            }
        }

        // =========================================================
        // PLUS BUTTON CLICK
        // =========================================================
        holder.binding.plusBottomRight.setOnClickListener {
            getSelectedTheStory(
                3,
                item,
                position,
                holder.binding.root
            )
        }

        // =========================================================
        // NAME CLICK
        // =========================================================
        holder.binding.name.setOnClickListener {
            getSelectedTheStory(
                3,
                item,
                position,
                holder.binding.root
            )
        }

        // =========================================================
        // UPLOAD LAYOUT CLICK
        // =========================================================
        holder.binding.uploadLayout.setOnClickListener {
            getSelectedTheStory(
                3,
                item,
                position,
                holder.binding.uploadLayout
            )
        }
    }

    // =============================================================
    // UPDATE STORIES
    // =============================================================
    @SuppressLint("NotifyDataSetChanged")
    fun updateStories(storiesList: List<StoryUser>) {

        Log.e(
            "STATUS_ADAPTER",
            "updateStories size = ${storiesList.size}"
        )

        // Keep the active upload indicator visible when the stories API refreshes
        // and replaces the list while an upload is still running.
        list.clear()
        list.addAll(storiesList)

        notifyDataSetChanged()
    }
}