package com.xbulkloader.data.session

import android.webkit.CookieManager
import android.webkit.WebStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** Reads and clears the X login session stored in the app's WebView cookie jar. */
object XSession {
    const val HOME_URL = "https://x.com"
    const val LOGIN_URL = "https://x.com/i/flow/login"

    fun hasAuthCookie(cookie: String?): Boolean {
        if (cookie.isNullOrBlank()) return false
        return cookie.split(';').any { part ->
            val trimmed = part.trim()
            trimmed.startsWith("auth_token=") && trimmed.substringAfter('=').isNotBlank()
        }
    }

    fun isLoggedIn(): Boolean {
        val cookie = runCatching { CookieManager.getInstance().getCookie(HOME_URL) }.getOrNull()
        return hasAuthCookie(cookie)
    }

    /** Removes all cookies and web storage. Never logs cookie values. */
    suspend fun clearAll() = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies {
                cookieManager.flush()
                runCatching { WebStorage.getInstance().deleteAllData() }
                if (continuation.isActive) continuation.resume(Unit)
            }
        }
    }
}
