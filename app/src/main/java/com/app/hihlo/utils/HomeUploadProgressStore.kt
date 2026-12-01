package com.app.hihlo.utils

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

/**
 * Process-wide upload progress shared by Home and media/upload Activities.
 * Activity-scoped ViewModels do not share LiveData across separate Activities.
 */
object HomeUploadProgressStore {
    private val progress = MutableLiveData<Int?>(null)
    @Volatile private var latest: Int? = null

    fun liveData(): LiveData<Int?> = progress

    fun current(): Int? = latest

    fun update(value: Int?) {
        val normalized = value?.coerceIn(0, 100)
        latest = normalized
        progress.postValue(normalized)
    }
}
