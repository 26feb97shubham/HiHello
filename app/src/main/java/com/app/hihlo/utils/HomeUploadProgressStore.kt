package com.app.hihlo.utils

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

/**
 * Process-wide upload progress shared by Home and media/upload Activities.
 * Activity-scoped ViewModels do not share LiveData across separate Activities.
 */
object HomeUploadProgressStore {
    private val progress = MutableLiveData<Int?>(null)

    fun liveData(): LiveData<Int?> = progress

    fun current(): Int? = progress.value

    fun update(value: Int?) {
        progress.postValue(value?.coerceIn(0, 100))
    }
}
