package com.app.hihlo.ui.signUpToHome

import android.content.Intent
import android.graphics.Color
import android.graphics.PorterDuff
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.method.HideReturnsTransformationMethod
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.util.Log
import android.view.View
import androidx.core.content.ContextCompat
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import com.app.hihlo.R
import com.app.hihlo.base.BaseNewFragment
import com.app.hihlo.databinding.FragmentSigninBinding
import com.app.hihlo.model.get_profile.UserDetailsX
import com.app.hihlo.preferences.FCM_TOKEN
import com.app.hihlo.preferences.IS_LOGIN
import com.app.hihlo.preferences.LOGIN_DATA
import com.app.hihlo.preferences.Preferences
import com.app.hihlo.ui.home.activity.HomeActivity
import com.app.hihlo.utils.ChatUtils
import com.app.hihlo.utils.CommonUtils
import com.app.hihlo.utils.logD
import com.app.hihlo.utils.network_utils.ProcessDialog
import com.app.hihlo.utils.startScreen
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import kotlin.getValue

class SigninFragment :
    BaseNewFragment<FragmentSigninBinding, SignUpToHomeViewModel>(R.layout.fragment_signin) {

    val mViewModel: SignUpToHomeViewModel by activityViewModels()
    private var isPassHidden = true
    lateinit var firestore: FirebaseFirestore
    private lateinit var googleSignInClient: GoogleSignInClient
    private val RC_SIGN_IN = 1001
    private lateinit var firebaseAuth: FirebaseAuth
    private var googleClientConfigured = false
    private var isGoogleAuthInProgress = false

    override fun onInitDataBinding(viewBinding: FragmentSigninBinding) {
        mViewModel.mEmailIdLiveData.value = ""
        mViewModel.mPasswordLiveData.value = ""
        mViewModel.mDeviceTokenLiveData.value =
            Preferences.getStringPreference(requireContext(), FCM_TOKEN)
        setObserver()
        setUpGoogleSignUp()
        clickTermsConditions(viewBinding)
        clickDoNotHaveAccount(viewBinding)
        setPasswordToggle(viewBinding)
        onClick(viewBinding)
    }

    private fun setObserver() {
        mViewModel.loginResponse.observe(viewLifecycleOwner) { event ->
            val response = event?.peekContent() ?: return@observe
            val payload = response.payload
            if (payload != null) {
                isGoogleAuthInProgress = false
                ProcessDialog.dismissDialog(true)
                Preferences.setStringPreference(requireContext(), IS_LOGIN, "2")
                Preferences.setCustomModelPreference<LoginResponse>(requireContext(), LOGIN_DATA, response)
                com.app.hihlo.utils.AccountSessionManager.saveSession(requireContext(), response)
                CommonUtils.hideKeyboard(requireActivity())
                updateUserOnFirebase(payload)
                startScreen(HomeActivity())
                requireActivity().finish()
            } else if (isGoogleAuthInProgress) {
                isGoogleAuthInProgress = false
                ProcessDialog.dismissDialog(true)
                showToast(response.message?.takeIf { it.isNotBlank() } ?: "Your Google account could not be linked to HiHello.")
            }
            mViewModel.loginResponse.value = null
        }

        mViewModel.socialLoginResponse.observe(viewLifecycleOwner) {
            if (it?.peekContent() != null) {
                it.peekContent().payload?.let { data ->
                    Preferences.setStringPreference(requireContext(), IS_LOGIN, "2")
                    Preferences.setCustomModelPreference<LoginResponse>(
                        requireContext(),
                        LOGIN_DATA,
                        it.peekContent()
                    )
                    com.app.hihlo.utils.AccountSessionManager.saveSession(requireContext(), it.peekContent())
                    CommonUtils.hideKeyboard(requireActivity())
                    updateUserOnFirebase(it.peekContent().payload)

                    startScreen(HomeActivity())
                    requireActivity().finish()
                }
                mViewModel.socialLoginResponse.value = null
            }
        }
    }

    fun updateUserOnFirebase(payload: LoginPayload?) {
        val dataHashMap = hashMapOf(
            "userId" to payload?.userId,
            "name" to payload?.fullName,
            "email" to payload?.email,
            "status" to "online",
            "mobileNumber" to "",
            "device_platform" to "android",
            "fcm_token" to Preferences.getStringPreference(requireContext(), FCM_TOKEN),
            "createdAt" to ChatUtils.getUidLoggedIn(),
            "profilePicture" to ""
        )

        firestore.collection("Users").document(payload?.userId.toString()).set(dataHashMap)
            .addOnSuccessListener {
                logD("Google Login Success: $it")
            }.addOnFailureListener { error ->
                logD("Google Login Error: $error")
            }
    }

    fun LoginPayload.toUserDetailsX(): UserDetailsX {
        return UserDetailsX(
            id = this.userId,
            name = if (this.name?.isNotEmpty() == true && this.name != "") this.name else this.fullName,
            username = this.username,
            email = this.email,
            phone = this.phone,
            dob = this.dob,
            city = this.city,
            country = this.country,
            about = null,

            profileImage = this.profileImage,
            profile_image = this.profileImage,

            isCreator = this.isCreator,
            role = if (this.isCreator == 1) "Creator" else "User", // optional mapping

            followers_count = null,
            following_count = null,
            gender = null,
            interest_name = null,
            is_verified = null,
            posts_count = null,
            blockStatus = null,
            reels_count = null,
            is_following = null,
            is_seen = null,
            user_live_status = null,
            creatorStatus = null,
            isStoryUploaded = null,
            is_story_uploaded = null,
            story = null,
            myStory = null,
            notificationSettings = null
        )
    }

    private fun setUpGoogleSignUp() {
        firestore = FirebaseFirestore.getInstance()
        firebaseAuth = FirebaseAuth.getInstance()
        val webClientId = getString(R.string.default_web_client_id).trim()
        googleClientConfigured = webClientId.isNotEmpty()
        if (!googleClientConfigured) {
            Log.e("GoogleSignIn", "default_web_client_id is empty; check Firebase google-services.json")
        }
        val optionsBuilder = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
        if (googleClientConfigured) optionsBuilder.requestIdToken(webClientId)
        googleSignInClient = GoogleSignIn.getClient(requireActivity(), optionsBuilder.build())
    }

    private fun clickTermsConditions(viewBinding: FragmentSigninBinding) {
        val fullText = "I agree to Terms & Conditions and Privacy Policy of the App"
        val spannableString = SpannableString(fullText)
        val termsClickable = object : ClickableSpan() {
            override fun onClick(widget: View) {
                val bundle = Bundle()
                bundle.putString("screen", "termsCondition")
                findNavController().navigate(R.id.termsConditionsFragment, bundle)
            }

            override fun updateDrawState(ds: TextPaint) {
                super.updateDrawState(ds)
                ds.color =
                    ContextCompat.getColor(requireActivity(), R.color.theme) // your link color
                ds.isUnderlineText = false
            }
        }

        val privacyClickable = object : ClickableSpan() {
            override fun onClick(widget: View) {
                val bundle = Bundle()
                bundle.putString("screen", "privacy")
                findNavController().navigate(R.id.termsConditionsFragment, bundle)
            }

            override fun updateDrawState(ds: TextPaint) {
                super.updateDrawState(ds)
                ds.color = ContextCompat.getColor(requireActivity(), R.color.theme)
                ds.isUnderlineText = false
            }
        }
        val termsStart = fullText.indexOf("Terms & Conditions")
        val termsEnd = termsStart + "Terms & Conditions".length
        val privacyStart = fullText.indexOf("Privacy Policy")
        val privacyEnd = privacyStart + " Privacy Policy".length

        spannableString.setSpan(
            termsClickable,
            termsStart,
            termsEnd,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        spannableString.setSpan(
            privacyClickable,
            privacyStart,
            privacyEnd,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        viewBinding.tvTermsConditions.text = spannableString
        viewBinding.tvTermsConditions.movementMethod = LinkMovementMethod.getInstance()
        viewBinding.tvTermsConditions.highlightColor = Color.TRANSPARENT
    }

    private fun clickDoNotHaveAccount(viewBinding: FragmentSigninBinding) {
        viewBinding.tvDoNotHaveAccount.setOnClickListener {
            findNavController().navigate(R.id.registrationFragment)
        }
        viewBinding.layoutDoNotHaveAccount.setOnClickListener {
            findNavController().navigate(R.id.registrationFragment)
        }
    }

    private fun setPasswordToggle(viewBinding: FragmentSigninBinding) {
        viewBinding.ivPasswordToggle.setColorFilter(
            ContextCompat.getColor(
                requireContext(),
                R.color.white
            ), PorterDuff.Mode.SRC_IN
        )
        viewBinding.etPassword.transformationMethod = CommonUtils.DotPasswordTransformationMethod
        viewBinding.ivPasswordToggle.setOnClickListener {
            isPassHidden = if (isPassHidden) {
                viewBinding.ivPasswordToggle.setImageResource(R.drawable.open_eye_2)
                viewBinding.etPassword.transformationMethod =
                    HideReturnsTransformationMethod.getInstance()
                false
            } else {
                viewBinding.ivPasswordToggle.setImageResource(R.drawable.close_eye_2)
                viewBinding.etPassword.transformationMethod =
                    CommonUtils.DotPasswordTransformationMethod
                true
            }
            viewBinding.etPassword.setSelection(viewBinding.etPassword.text.toString().length)
        }
    }

    private fun onClick(viewBinding: FragmentSigninBinding) {
        viewBinding.etEmail.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT) {
                viewBinding.etPassword.requestFocus()
                true
            } else {
                false
            }
        }

        viewBinding.etPassword.setOnEditorActionListener { _, actionId, event ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == android.view.KeyEvent.KEYCODE_ENTER && event.action == android.view.KeyEvent.ACTION_DOWN)
            ) {
                viewBinding.btnLogin.performClick()
                true
            } else {
                false
            }
        }

        viewBinding.btnLogin.setOnClickListener {
            mViewModel.loginApi()
        }

        viewBinding.forgotPasswordLayout.setOnClickListener {
            val bundle = Bundle()
            bundle.putString("from", "login")
            findNavController().navigate(R.id.forgotPasswordFragment, bundle)
        }

        viewBinding.clGoogleLogin.setOnClickListener {
            signInWithGoogle()
        }
    }

    private fun signInWithGoogle() {
        if (!googleClientConfigured) {
            showToast("Google Sign-In configuration is missing. Please contact support.")
            return
        }
        isGoogleAuthInProgress = true
        ProcessDialog.showDialog(requireActivity(), true)
        try {
            // Do not sign out before launching the chooser; it races with the account flow.
            startActivityForResult(googleSignInClient.signInIntent, RC_SIGN_IN)
        } catch (error: Exception) {
            isGoogleAuthInProgress = false
            ProcessDialog.dismissDialog(true)
            Log.e("GoogleSignIn", "Unable to launch Google account chooser", error)
            showToast("Unable to start Google Sign-In. Please try again.")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != RC_SIGN_IN) return
        try {
            val account = GoogleSignIn.getSignedInAccountFromIntent(data)
                .getResult(ApiException::class.java)
            val idToken = account?.idToken?.takeIf { it.isNotBlank() }
            if (idToken == null) {
                isGoogleAuthInProgress = false
                ProcessDialog.dismissDialog(true)
                Log.e("GoogleSignIn", "Google returned an empty ID token; verify Web Client ID and OAuth clients")
                showToast("Google sign-in could not get an ID token. Please check app configuration.")
                return
            }
            // Never write the ID token to Logcat; it is a bearer credential.
            firebaseAuthWithGoogle(idToken)
        } catch (e: ApiException) {
            isGoogleAuthInProgress = false
            ProcessDialog.dismissDialog(true)
            Log.e("GoogleSignIn", "Account selection failed with status code " + e.statusCode, e)
            if (e.statusCode != 12501) showToast("Google Sign-In failed (code " + e.statusCode + "). Please try again.")
        } catch (e: Exception) {
            isGoogleAuthInProgress = false
            ProcessDialog.dismissDialog(true)
            Log.e("GoogleSignIn", "Unexpected account selection error", e)
            showToast("Google Sign-In failed. Please try again.")
        }
    }

    private fun firebaseAuthWithGoogle(idToken: String) {
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        firebaseAuth.signInWithCredential(credential)
            .addOnCompleteListener(requireActivity()) { task ->
                ProcessDialog.dismissDialog(true)
                if (task.isSuccessful) {
                    val firebaseUser = task.result?.user ?: firebaseAuth.currentUser
                    if (firebaseUser == null) {
                        isGoogleAuthInProgress = false
                        Log.e("GoogleSignIn", "Firebase sign-in succeeded without a Firebase user")
                        showToast("Google authentication did not return a user. Please retry.")
                    } else {
                        hitSocialLoginApi(firebaseUser)
                    }
                } else {
                    isGoogleAuthInProgress = false
                    Log.e("GoogleSignIn", "Firebase credential exchange failed", task.exception)
                    showToast(task.exception?.localizedMessage ?: "Firebase authentication failed. Please try again.")
                }
            }
    }

    private fun hitSocialLoginApi(currentUser: FirebaseUser?) {
        val socialLoginRequest = SocialLoginRequest(
            name = currentUser?.displayName,
            email = currentUser?.email,
            profile_image = currentUser?.photoUrl?.toString(),
            social_id = currentUser?.uid,
            social_type = "G",
            deviceToken = Preferences.getStringPreference(requireContext(), FCM_TOKEN),
            deviceType = "A"
        )
        mViewModel.socialLoginApi(socialLoginRequest)
    }

    override fun getViewModel(): SignUpToHomeViewModel {
        return mViewModel
    }
}