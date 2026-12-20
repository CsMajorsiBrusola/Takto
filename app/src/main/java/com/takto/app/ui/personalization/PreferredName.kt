package com.takto.app.ui.personalization

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatActivity
import com.takto.app.R
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

internal class PreferredName(private val context: Context) {
    private val preferences = context.getSharedPreferences("takto_personalization", Context.MODE_PRIVATE)

    val value: String? get() = preferences.getString(NAME, null)
    val displayName: String get() = value ?: context.getString(R.string.personalization_stranger)

    val changes = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == NAME || key == null) trySend(displayName)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(displayName)
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun save(input: String, completeOnboarding: Boolean = false) {
        preferences.edit().apply {
            val name = normalizePreferredName(input)
            if (name.isEmpty()) remove(NAME) else putString(NAME, name)
            if (completeOnboarding) putBoolean(ONBOARDING_COMPLETED, true)
        }.apply()
    }

    @Suppress("DEPRECATION")
    fun showOnFirstLaunch(activity: AppCompatActivity) {
        if (preferences.getBoolean(ONBOARDING_COMPLETED, false)) return
        val installed = context.packageManager.getPackageInfo(context.packageName, 0)
        if (installed.firstInstallTime != installed.lastUpdateTime) {
            preferences.edit().putBoolean(ONBOARDING_COMPLETED, true).apply()
            return
        }
        PreferredNameDialog.show(activity, onboarding = true)
    }

    private companion object {
        const val NAME = "preferred_name"
        const val ONBOARDING_COMPLETED = "preferred_name_onboarding_completed"
    }
}

internal fun normalizePreferredName(input: String): String {
    val trimmed = input.trim()
    val end = trimmed.offsetByCodePoints(0, trimmed.codePointCount(0, trimmed.length).coerceAtMost(48))
    return trimmed.substring(0, end).trimEnd()
}
