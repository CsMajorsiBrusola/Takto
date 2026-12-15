package com.takto.app

import android.util.Log

internal inline fun logMetadata(message: () -> String) {
    if (BuildConfig.DEBUG && Log.isLoggable("TaktoMetadata", Log.DEBUG)) {
        Log.d("TaktoMetadata", message())
    }
}
