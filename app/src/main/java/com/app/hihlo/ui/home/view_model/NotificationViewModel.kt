package com.app.hihlo.ui.home.view_model

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.hihlo.model.common_response.CommonResponse
import com.app.hihlo.model.notification.response.GetNotificationActorsResponse
import com.app.hihlo.model.notification.response.GetNotificationListResponse
import com.app.hihlo.network_call.repository.ApiRepository
import com.app.hihlo.utils.network_utils.Resources
import com.app.hihlo.utils.network_utils.SingleLiveEvent
import kotlinx.coroutines.launch
import retrofit2.HttpException

class NotificationViewModel: ViewModel() {

    private val notificationActorsLiveData =
        SingleLiveEvent<Resources<GetNotificationActorsResponse>>()

    fun getNotificationActorsLiveData(): LiveData<Resources<GetNotificationActorsResponse>> =
        notificationActorsLiveData

    fun hitNotificationActorsApi(
        token: String,
        reelOrPostId: Int,
        notificationType: String,
        limit: Int = 20,
        offset: Int = 0,
        page: Int = 0
    ) {
        notificationActorsLiveData.postValue(Resources.loading(null))
        viewModelScope.launch {
            try {
                notificationActorsLiveData.postValue(
                    Resources.success(
                        ApiRepository().getNotificationActorsApi(
                            token, reelOrPostId, notificationType, limit, offset, page
                        )
                    )
                )
            } catch (ex: Exception) {
                if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                notificationActorsLiveData.postValue(
                    Resources.error(ex.localizedMessage, null)
                )
            }
        }
    }

    private val notificationListLiveDate = SingleLiveEvent<Resources<GetNotificationListResponse>>()

    fun getNotificationLiveData(): LiveData<Resources<GetNotificationListResponse>> {
        return notificationListLiveDate
    }
    fun hitNotificationListDataApi(token: String, limit: String, page: String) {

        try {
            notificationListLiveDate.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    notificationListLiveDate.postValue(
                        Resources.success(
                            ApiRepository().getNotificationListApi(token, limit, page
                            )
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    notificationListLiveDate.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }


    private val readNotificationLiveData = SingleLiveEvent<Resources<CommonResponse>>()

    fun getReadNotificationLiveData(): LiveData<Resources<CommonResponse>> {
        return readNotificationLiveData
    }
    fun hitReadNotificationDataApi(token: String) {

        try {
            readNotificationLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    readNotificationLiveData.postValue(
                        Resources.success(
                            ApiRepository().notificationReadApi(token
                            )
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    readNotificationLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }



    private val deleteNotificationLiveData = SingleLiveEvent<Resources<CommonResponse>>()

    fun getDeleteNotificationLiveData(): LiveData<Resources<CommonResponse>> {
        return deleteNotificationLiveData
    }
    fun hitDeleteNotificationDataApi(token: String, id: String? = null) {

        try {
            deleteNotificationLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    deleteNotificationLiveData.postValue(
                        Resources.success(
                            ApiRepository().notificationDeleteApi(token, id
                            )
                        )
                    )
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex // HH-035
                    deleteNotificationLiveData.postValue(Resources.error(ex.localizedMessage, null))

                }
            }

        } catch (ex: Exception) {
            ex.printStackTrace()
        }
    }

    enum class SingleDeleteResult { DELETED, ALREADY_GONE, FAILED }

    /**
     * Deletes one notification row from swipe-to-delete. Each call reports its own result through
     * [onResult] (on the main thread), so quick consecutive swipes can't overwrite each other the way
     * a shared LiveData would.
     */
    fun deleteSingleNotification(
        token: String,
        item: GetNotificationListResponse.Payload,
        onResult: (SingleDeleteResult) -> Unit
    ) {
        val isGroup = item.notification_source.equals("group", ignoreCase = true)
        viewModelScope.launch {
            val result = try {
                val res = ApiRepository().notificationDeleteApi(
                    token,
                    item.id.toString(),
                    item.notification_source,
                    item.group_key?.takeIf { it.isNotBlank() }
                )
                if (res.status == 1 && res.code == 200) SingleDeleteResult.DELETED
                else SingleDeleteResult.FAILED
            } catch (e: HttpException) {
                // 404 on a normal notification means it is already gone, which is what the user wanted.
                // On a grouped row the id isn't a notification id, so a 404 means the delete did not happen.
                if (e.code() == 404 && !isGroup) SingleDeleteResult.ALREADY_GONE
                else SingleDeleteResult.FAILED
            } catch (e: Exception) {
                SingleDeleteResult.FAILED
            }
            onResult(result)
        }
    }

    private val followUserLiveData = SingleLiveEvent<Resources<CommonResponse>>()
    fun getFollowUserLiveData(): LiveData<Resources<CommonResponse>> = followUserLiveData

    fun hitFollowUserDataApi(token: String, request: com.app.hihlo.model.follow.request.FollowRequest) {
        try {
            followUserLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    followUserLiveData.postValue(
                        Resources.success(ApiRepository().getFollowUserApi(token, request))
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
    fun getUnfollowUserLiveData(): LiveData<Resources<CommonResponse>> = unfollowUserLiveData

    fun hitUnfollowUserDataApi(token: String, request: com.app.hihlo.model.follow.request.FollowRequest) {
        try {
            unfollowUserLiveData.postValue(Resources.loading(null))
            viewModelScope.launch {
                try {
                    unfollowUserLiveData.postValue(
                        Resources.success(ApiRepository().getUnfollowUserApi(token, request))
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
}