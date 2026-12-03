package com.app.hihlo.ui.profile.view_model

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.hihlo.model.coin_details.CoinDetailsResponse
import com.app.hihlo.model.common_response.CommonResponse
import com.app.hihlo.model.follow.request.FollowRequest
import com.app.hihlo.model.get_notification_setting.response.GetNotificationSettingResponse
import com.app.hihlo.model.get_profile.GetProfileResponse
import com.app.hihlo.model.get_profile.GetUserToCreatorStatusResponse
import com.app.hihlo.model.set_notification.SetNotificationRequest
import com.app.hihlo.model.update_call_charge.UpdateCallChargeResponse
import com.app.hihlo.network_call.repository.ApiRepository
import com.app.hihlo.utils.network_utils.Resources
import com.app.hihlo.utils.network_utils.SingleLiveEvent

import kotlinx.coroutines.launch



class GetProfileViewModel :ViewModel() {
    private val getPushNotificationLiveData = SingleLiveEvent<Resources<GetNotificationSettingResponse>>()
    fun getPushNotificationLiveData(): LiveData<Resources<GetNotificationSettingResponse>> {
        return getPushNotificationLiveData
    }
    fun hitGetPushNotificationApi(token: String) {
        try {
            getPushNotificationLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    getPushNotificationLiveData.postValue(
                        Resources.success(
                            ApiRepository().getNotificationSettingsApi(token)
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    getPushNotificationLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }

    private val setPushNotificationLiveData = SingleLiveEvent<Resources<CommonResponse>>()
    fun pushNotificationLiveData(): LiveData<Resources<CommonResponse>> {
        return setPushNotificationLiveData
    }
    fun hitSetPushNotificationApi(token: String, request: SetNotificationRequest) {
        try {
            setPushNotificationLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    setPushNotificationLiveData.postValue(
                        Resources.success(
                            ApiRepository().setNotificationApi(token, request)
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    setPushNotificationLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }



    var isMyProfileLoaded = false
    var cachedMyProfileResponse: GetProfileResponse? = null

    /**
     * Ids of the user's own posts/reels deleted from another screen (post list,
     * reel viewer, home feed) since My Profile last rendered. My Profile drops
     * them from its grid straight away and then reloads from the server, so the
     * deleted item disappears and the counts update, like Instagram.
     */
    val pendingDeletedPostIds = mutableSetOf<Int>()
    val pendingDeletedReelIds = mutableSetOf<Int>()

    fun onMyPostDeleted(postId: Int?) {
        postId?.let { pendingDeletedPostIds.add(it) }
        isMyProfileLoaded = false
    }

    fun onMyReelDeleted(reelId: Int?) {
        reelId?.let { pendingDeletedReelIds.add(it) }
        isMyProfileLoaded = false
    }

    fun hasPendingMyProfileDeletes(): Boolean =
        pendingDeletedPostIds.isNotEmpty() || pendingDeletedReelIds.isNotEmpty()

    private val profileLiveData = SingleLiveEvent<Resources<GetProfileResponse>>()

    private val userToCreatorStatusLiveData = SingleLiveEvent<Resources<GetUserToCreatorStatusResponse>>()
    private val updateCoinsLiveData = SingleLiveEvent<Resources<UpdateCallChargeResponse>>()


    fun getProfileLiveData(): LiveData<Resources<GetProfileResponse>> {
        return profileLiveData
    }

    fun getUserToCreatorStatusLiveData(): LiveData<Resources<GetUserToCreatorStatusResponse>> {
        return userToCreatorStatusLiveData
    }
    fun getGetUpdateCoinsLiveData(): LiveData<Resources<UpdateCallChargeResponse>> {
        return updateCoinsLiveData
    }
    fun hitProfileDataApi(token: String, page:String, limit:String) {
        try {
            profileLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    profileLiveData.postValue(
                        Resources.success(
                            ApiRepository().getProfileApi(token, page, limit
                            )
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    profileLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }

    fun hitUserToCreatorStatusDataApi(token: String) {
        try {
            userToCreatorStatusLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    userToCreatorStatusLiveData.postValue(
                        Resources.success(
                            ApiRepository().getUserToCreatorStatus(token)
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    userToCreatorStatusLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }

    fun hitUpdateCoinsApi(token: String, audioCoins:String, videoCoins:String) {
        try {
            updateCoinsLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    updateCoinsLiveData.postValue(
                        Resources.success(
                            ApiRepository().updateCoinsRequestApi(token, audioCoins, videoCoins)
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    updateCoinsLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }

    private val otherUserProfileLiveData = SingleLiveEvent<Resources<GetProfileResponse>>()

    fun getOtherUserProfileLiveData(): LiveData<Resources<GetProfileResponse>> {
        return otherUserProfileLiveData
    }
    fun hitOtherUserProfileDataApi(token: String, userId:String, page:String, limit:String) {

        try {
            otherUserProfileLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    otherUserProfileLiveData.postValue(
                        Resources.success(
                            ApiRepository().getOtherUserProfileApi(token, userId, page, limit
                            )
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    otherUserProfileLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }


    private val followUserLiveData = SingleLiveEvent<Resources<CommonResponse>>()

    fun getFollowUserLiveData(): LiveData<Resources<CommonResponse>> {
        return followUserLiveData
    }
    fun hitFollowUserDataApi(token: String, request:FollowRequest) {

        try {
            followUserLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    followUserLiveData.postValue(
                        Resources.success(
                            ApiRepository().getFollowUserApi(token, request
                            )
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    followUserLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }

    private val unfollowUserLiveData = SingleLiveEvent<Resources<CommonResponse>>()

    fun getUnfollowUserLiveData(): LiveData<Resources<CommonResponse>> {
        return unfollowUserLiveData
    }
    fun hitUnfollowUserDataApi(token: String, request:FollowRequest) {

        try {
            unfollowUserLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    unfollowUserLiveData.postValue(
                        Resources.success(
                            ApiRepository().getUnfollowUserApi(token, request)
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    unfollowUserLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }




    private val updateOnlineStatusLiveData = SingleLiveEvent<Resources<CommonResponse>>()

    fun getUpdateOnlineStatusLiveData(): LiveData<Resources<CommonResponse>> {
        return updateOnlineStatusLiveData
    }
    fun hitUpdateOnlineStatusDataApi(token: String, liveStatusId: Int) {

        try {
            updateOnlineStatusLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    updateOnlineStatusLiveData.postValue(
                        Resources.success(
                            ApiRepository().updateLiveStatusApi(token, liveStatusId)
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    updateOnlineStatusLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }


    private val getCoinDetailsLiveData = SingleLiveEvent<Resources<CoinDetailsResponse>>()

    fun getCoinDetailsLiveData(): LiveData<Resources<CoinDetailsResponse>> {
        return getCoinDetailsLiveData
    }
    fun hitCoinDetailsApi(token: String) {

        try {
            getCoinDetailsLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    getCoinDetailsLiveData.postValue(
                        Resources.success(
                            ApiRepository().coinDetailsApi(token)
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    getCoinDetailsLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }
}