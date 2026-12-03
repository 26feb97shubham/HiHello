package com.app.hihlo.ui.HomeNew.adapter

import android.annotation.SuppressLint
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
import com.app.hihlo.utils.BlurTransformation
import com.bumptech.glide.Glide
import com.bumptech.glide.load.MultiTransformation
import com.bumptech.glide.load.resource.bitmap.CenterCrop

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
    private var uploadStage: String? = null

    fun updateUploadProgress(progress: Int?) {
        val wasUploading = uploadProgress != null
        val newProgress = progress?.coerceIn(0, 100)
        if (newProgress == uploadProgress) return
        uploadProgress = newProgress
        if (list.isEmpty()) return
        if (wasUploading == (newProgress != null)) {
            // Only the number changed: update the label without reloading the blurred photo.
            notifyItemChanged(0, PAYLOAD_UPLOAD_PROGRESS)
        } else {
            // Upload started or finished: rebind so the photo switches blurred <-> sharp.
            notifyItemChanged(0)
        }
    }

    fun updateUploadStage(stage: String?) {
        if (stage == uploadStage) return
        uploadStage = stage
        if (list.isEmpty()) return
        notifyItemChanged(0, PAYLOAD_UPLOAD_PROGRESS)
    }

    private fun stageLabel(): String = when (uploadStage) {
        "uploading" -> "Uploading..."
        "queued" -> "Queued..."
        else -> "Processing..."
    }

    private fun bindUploadProgress(holder: ViewHolder, isUploading: Boolean) {
        val stageLabel = stageLabel()
        val percent = uploadProgress ?: 0
        holder.binding.uploadText.text = if (isUploading) stageLabel else "Upload"
        holder.uploadDimOverlay.isVisible = isUploading
        holder.uploadPercentLabel.isVisible = isUploading
        holder.uploadPercentLabel.text = "$percent%"
        holder.uploadPercentLabel.contentDescription =
            if (isUploading) "$stageLabel $percent percent" else null
    }

    inner class ViewHolder(val binding: AdapterStoriesRecyclerBinding) :
        RecyclerView.ViewHolder(binding.root) {
        val uploadDimOverlay = View(binding.root.context).apply {
            // The overlay container is 94dp but the avatar photo is 74dp, so inset by 10dp
            // to keep the tint exactly on the blurred photo instead of spilling around it.
            val inset = (10 * binding.root.resources.displayMetrics.density).toInt()
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply { setMargins(inset, inset, inset, inset) }
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                // Light tint only; the blur already separates the text from the photo.
                setColor(0x4D000000)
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
            textSize = 16f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
            isVisible = false
            isClickable = false
            isFocusable = false
        }

        init {
            // While an upload runs, the profile photo is blurred and the live WorkManager
            // percentage is shown at its exact center. No progress ring/bar is displayed.
            binding.storyUploadRingContainer.addView(uploadDimOverlay)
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

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (position == 0 && payloads.isNotEmpty() && payloads.all { it == PAYLOAD_UPLOAD_PROGRESS }) {
            bindUploadProgress(holder, uploadProgress != null)
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    @SuppressLint("UseCompatLoadingForDrawables")
    override fun onBindViewHolder(holder: ViewHolder, position: Int) {

        val item = list[position]
        val isUploading = position == 0 && uploadProgress != null

        // =========================================================
        // MY STORY
        // =========================================================
        if (position == 0) {

            holder.binding.plusBottomRight.isVisible = !isUploading && !item.isStoriesUploaded
            holder.binding.uploadLayout.isVisible = true
            holder.binding.storyUploadRingContainer.isVisible = isUploading
            bindUploadProgress(holder, isUploading)
            holder.binding.uploadIcon.isVisible = !isUploading
            holder.binding.uploadLayout.isEnabled = !isUploading
            holder.binding.uploadLayout.alpha = if (isUploading) 0.85f else 1f

            holder.binding.otherStoryCardview.isVisible = false

            holder.binding.myStoryGradient.isVisible = true

            holder.binding.name.visibility = View.INVISIBLE

            holder.binding.myStoryImageView.alpha = 1f

            // Blur the profile photo while uploading (Instagram-style) so the centered
            // percentage reads clearly; show it sharp again once the upload ends.
            val avatarRequest = Glide.with(holder.binding.root.context)
                .load(item.userDetail.profile_image)
                .placeholder(R.drawable.profile_placeholder)
                .error(R.drawable.profile_placeholder)
            if (isUploading) {
                avatarRequest
                    .transform(MultiTransformation(CenterCrop(), BlurTransformation()))
                    .into(holder.binding.myStoryImageView)
            } else {
                avatarRequest.into(holder.binding.myStoryImageView)
            }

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
                    if (item.isStoriesUploaded || item.stories.isNotEmpty()) 2 else 3,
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

    private companion object {
        const val PAYLOAD_UPLOAD_PROGRESS = "upload_progress"
    }
}
