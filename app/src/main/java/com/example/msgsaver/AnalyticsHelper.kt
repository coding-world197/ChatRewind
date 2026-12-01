package com.example.msgsaver

import android.content.Context
import android.os.Bundle
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.analytics.ktx.analytics
import com.google.firebase.ktx.Firebase

/**
 * Thin wrapper around Firebase Analytics.
 * All data this sends goes only to OUR Firebase console (visible only to the app's
 * developer account) - it is never shown to end users and never leaves Google's/our
 * own Firebase project. No message content, status, or voice-note content is ever logged
 * here - only which screen was viewed and basic counts, for understanding real usage.
 */
object AnalyticsHelper {
    private var analytics: FirebaseAnalytics? = null

    fun init(ctx: Context) {
        if (analytics == null) analytics = Firebase.analytics
    }

    /** Call when the user switches to a tab, so we know which features are actually used. */
    fun logScreenView(screenName: String) {
        analytics?.logEvent(FirebaseAnalytics.Event.SCREEN_VIEW, Bundle().apply {
            putString(FirebaseAnalytics.Param.SCREEN_NAME, screenName)
            putString(FirebaseAnalytics.Param.SCREEN_CLASS, screenName)
        })
    }

    /** Call for simple counted actions - e.g. a status saved, a message found deleted, etc. */
    fun logEvent(name: String, params: Map<String, String> = emptyMap()) {
        analytics?.logEvent(name, Bundle().apply {
            params.forEach { (k, v) -> putString(k, v) }
        })
    }
}
