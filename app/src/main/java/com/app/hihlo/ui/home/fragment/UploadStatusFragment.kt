package com.app.hihlo.ui.home.fragment

import android.app.Activity.RESULT_OK
import android.content.Intent
import android.content.res.Resources
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.fragment.app.activityViewModels
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.core.net.toUri
import com.app.hihlo.R
import com.app.hihlo.base.BaseFragment
import com.app.hihlo.databinding.FragmentUploadStatusBinding
import com.app.hihlo.preferences.LOGIN_DATA
import com.app.hihlo.preferences.Preferences
import com.app.hihlo.preferences.UserPreference
import com.app.hihlo.ui.home.activity.UploadStatusActivity
import com.app.hihlo.ui.reels.view_model.AddReelViewModel
import com.app.hihlo.utils.getString
import com.app.hihlo.utils.MultipartUtils
import com.app.hihlo.ui.signUpToHome.LoginResponse
import com.bumptech.glide.Glide
import java.io.File

class UploadStatusFragment : BaseFragment<FragmentUploadStatusBinding>() {

    override fun getLayoutId(): Int {
        return R.layout.fragment_upload_status
    }

    private val viewModel: AddReelViewModel by activityViewModels()
    private var previewPlayer: ExoPlayer? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            val statusBarInset = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars()).top
            val navBarInset = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
            val imeInset = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom

            (binding.headerLayout.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.topMargin = statusBarInset.coerceAtLeast(16)
                binding.headerLayout.layoutParams = lp
            }

            val bottomPadding = if (imeInset > 0) imeInset else (navBarInset + 16)
            binding.scrollContent.setPadding(0, 0, 0, bottomPadding)

            if (imeInset > 0) {
                binding.scrollContent.post {
                    if (isAdded) {
                        binding.scrollContent.smoothScrollTo(0, binding.tvCaption.top)
                    }
                }
            }

            insets
        }

        binding.caption.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                binding.scrollContent.postDelayed({
                    if (isAdded) {
                        binding.scrollContent.smoothScrollTo(0, binding.tvCaption.top)
                    }
                }, 100)
            }
        }
        binding.caption.setOnClickListener {
            binding.scrollContent.postDelayed({
                if (isAdded) {
                    binding.scrollContent.smoothScrollTo(0, binding.tvCaption.top)
                }
            }, 100)
        }

        setUI()
        onClick()
    }

    override fun initView(savedInstanceState: Bundle?) {
        activity?.window?.decorView?.viewTreeObserver?.addOnGlobalLayoutListener {
            if (!isAdded) {
                return@addOnGlobalLayoutListener
            }

            val rect = Rect()
            activity?.window?.decorView?.getWindowVisibleDisplayFrame(rect)
            val screenHeight =
                activity?.window?.decorView?.height ?: return@addOnGlobalLayoutListener
            val keyboardHeight = screenHeight - rect.bottom
            val isKeyboardVisible = keyboardHeight > screenHeight * 0.15

            if (isKeyboardVisible) {
                if (binding.scrollContent.paddingBottom < keyboardHeight) {
                    binding.scrollContent.setPadding(0, 0, 0, keyboardHeight)
                }
                binding.scrollContent.post {
                    if (isAdded) {
                        binding.scrollContent.smoothScrollTo(0, binding.tvCaption.top)
                    }
                }
            }
        }
    }

    private fun dpToPx(): Int {
        return (20 * Resources.getSystem().displayMetrics.density).toInt()
    }

    private fun setUI() {
        val file = UserPreference.uploadStatusFile ?: return
        val isVideo = MultipartUtils.isVideo(file)
        binding.selectedImageView.visibility = if (isVideo) View.GONE else View.VISIBLE
        binding.previewVideoView.visibility = if (isVideo) View.VISIBLE else View.GONE

        if (isVideo) {
            previewPlayer?.release()
            previewPlayer = ExoPlayer.Builder(requireContext()).build().also { player ->
                binding.previewVideoView.player = player
                player.repeatMode = Player.REPEAT_MODE_ONE
                player.setMediaItem(MediaItem.fromUri(file.toUri()))
                player.prepare()
                player.playWhenReady = false
            }
            binding.previewVideoView.setOnClickListener {
                previewPlayer?.let { player ->
                    player.playWhenReady = !player.playWhenReady
                }
            }
        } else {
            binding.previewVideoView.setOnClickListener(null)
            Glide.with(requireContext()).load(file).into(binding.selectedImageView)
        }
    }

    override fun onDestroyView() {
        binding.previewVideoView.player = null
        previewPlayer?.release()
        previewPlayer = null
        super.onDestroyView()
    }

    private fun onClick() {
        binding.backButton.setOnClickListener { (activity as? UploadStatusActivity)?.finish() }
        binding.btnDone.setOnClickListener { beginBackgroundStoryUpload() }
        binding.uploadButton.setOnClickListener { beginBackgroundStoryUpload() }
    }

    private var isStoryUploadStarting = false

    private fun beginBackgroundStoryUpload() {
        if (isStoryUploadStarting) return
        val file = UserPreference.uploadStatusFile?.takeIf { it.exists() && it.isFile && it.length() > 0L }
        if (file == null) {
            android.widget.Toast.makeText(requireContext(), "Selected story media is missing", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val authToken = Preferences.getCustomModelPreference<LoginResponse>(requireContext(), LOGIN_DATA)?.payload?.authToken.orEmpty()
        if (authToken.isBlank()) {
            android.widget.Toast.makeText(requireContext(), "Please login again to upload story", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        isStoryUploadStarting = true
        binding.btnDone.isEnabled = false
        binding.uploadButton.isEnabled = false

        val token = "Bearer $authToken"
        val appContext = requireContext().applicationContext
        val assetType = if (MultipartUtils.isVideo(file)) "V" else "I"
        val captionText = binding.caption.getString()
        val uploadActivity = activity as? UploadStatusActivity

        // Explicitly bring the existing HomeActivity to the foreground. Finishing
        // this Activity alone can reveal an intermediate picker/editor Activity when
        // the Story flow was launched from a non-Home entry point.
        val homeIntent = Intent(requireActivity(), com.app.hihlo.ui.home.activity.HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("target_fragment", "home")
        }
        requireActivity().startActivity(homeIntent)
        // Skip the Activity transition animation; the Home task is already on top.
        uploadActivity?.overridePendingTransition(0, 0)
        uploadActivity?.setResult(RESULT_OK, Intent().putExtra("statusUploaded", "true"))
        uploadActivity?.finish()
        uploadActivity?.overridePendingTransition(0, 0)

        // Use the same process-scoped coroutine handoff as Post/Reel uploads.
        // It waits for Home's next display frame without a timing-based Handler delay.
        viewModel.enqueueAfterHomeFrame {
            viewModel.enqueueBackgroundUpload(
                context = appContext,
                token = token,
                uploadType = "status",
                assetType = assetType,
                caption = captionText,
                mediaFiles = listOf(file)
            )
        }
    }
}
