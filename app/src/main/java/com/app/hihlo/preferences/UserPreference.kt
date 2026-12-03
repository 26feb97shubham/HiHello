package com.app.hihlo.preferences

import android.net.Uri
import java.io.File

/**
 * In-memory app state. The media-editor selection fields below are also written to a small
 * preferences file, so that the editor still has its media after Android kills the process in
 * the background (camera app, low memory) and restores the screen (HH-022).
 */
object UserPreference {
    private const val KEY_MEDIA_TYPE = "selected_media_type"
    private const val KEY_URI = "selected_uri"
    private const val KEY_URI_LIST = "selected_media_list"
    private const val KEY_UPLOAD_TYPE = "selected_media_to_upload"
    private const val KEY_CROP_RATIO = "selected_crop_ratio"
    private const val KEY_UPLOAD_SOURCE = "media_upload_source"
    private const val KEY_TRIM_START = "trim_start_ms"
    private const val KEY_TRIM_END = "trim_end_ms"

    var token = ""
    var selectedGender:Int?=null
    var selectedMediaType: String = MediaSelectionStore.getString(KEY_MEDIA_TYPE, "")
        set(value) { field = value; MediaSelectionStore.putString(KEY_MEDIA_TYPE, value) }
    // while selecting post or reel to upload from gallery
    var seletedUri: Uri = MediaSelectionStore.getUri(KEY_URI)
        set(value) { field = value; MediaSelectionStore.putUri(KEY_URI, value) }
    // multi-image post selection (up to 10). Assign a new list to change it; it is saved on set.
    var selectedMediaList: MutableList<Uri> = MediaSelectionStore.getUriList(KEY_URI_LIST)
        set(value) { field = value; MediaSelectionStore.putUriList(KEY_URI_LIST, value) }
    var selectedMediaToUpload: String = MediaSelectionStore.getString(KEY_UPLOAD_TYPE, "")  //post or reel
        set(value) { field = value; MediaSelectionStore.putString(KEY_UPLOAD_TYPE, value) }
    var selectedCropRatio: Int = MediaSelectionStore.getInt(KEY_CROP_RATIO, 2)
        set(value) { field = value; MediaSelectionStore.putInt(KEY_CROP_RATIO, value) }
    var isChatFragmentOpen="0"
    var SERVER_KEY = "{inserserverkey}"
    var navigatedToMyProfile = false

    var AGORA_TOKEN = "agoraToken"
    var CHANNEL_NAME = "channelName"
    var CALLER_USER_IMAGE = "calluserimage"
    var USER_NAME = "USER_NAME"
    var CITY_COUNTRY = "CITY_COUNTRY"


    var CALL_USER_NAME = "callusernname"
    var OTHER_USER_ID = "otherUserId"
    var CALL_TYPE = "callType"
    var U_ID = "msgId"

    var CALL_ID = "CALL_ID"

    var mediaUploadSource: String = MediaSelectionStore.getString(KEY_UPLOAD_SOURCE, "")
        set(value) { field = value; MediaSelectionStore.putString(KEY_UPLOAD_SOURCE, value) }
    var selectedVideoTrimStartMs: Long = MediaSelectionStore.getLong(KEY_TRIM_START, 0L)
        set(value) { field = value; MediaSelectionStore.putLong(KEY_TRIM_START, value) }
    var selectedVideoTrimEndMs: Long = MediaSelectionStore.getLong(KEY_TRIM_END, -1L)
        set(value) { field = value; MediaSelectionStore.putLong(KEY_TRIM_END, value) }



    var CHAT_PUSH_NOTIFICATION_ID: String?=null
    var IS_CALLING_SCREEN_OPENED = false

    var uploadStatusFile: File? = null

}
