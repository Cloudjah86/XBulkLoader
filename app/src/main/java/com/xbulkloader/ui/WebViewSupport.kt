package com.xbulkloader.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import java.util.Locale

internal fun isXHost(host: String?): Boolean {
    val lower = host?.lowercase(Locale.ROOT) ?: return false
    return lower == "x.com" || lower.endsWith(".x.com") ||
        lower == "twitter.com" || lower.endsWith(".twitter.com")
}

/** Shared secure WebView defaults for the login and scan pages. */
internal fun configureXWebView(view: WebView, context: Context) {
    val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    WebView.setWebContentsDebuggingEnabled(debuggable)
    view.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    view.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = false
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        builtInZoomControls = false
        displayZoomControls = false
        mediaPlaybackRequiresUserGesture = true
        cacheMode = WebSettings.LOAD_DEFAULT
        safeBrowsingEnabled = true
        setGeolocationEnabled(false)
    }
    val cookies = CookieManager.getInstance()
    cookies.setAcceptCookie(true)
    cookies.setAcceptThirdPartyCookies(view, true)
    view.webChromeClient = WebChromeClient()
}

/**
 * Keeps X pages inside the WebView and opens all other web links in the
 * external browser. Non-web schemes (intent:, file:, javascript:, ...) are blocked.
 */
internal fun interceptExternalUri(uri: Uri, context: Context): Boolean {
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    if (scheme != "https" && scheme != "http") return true
    if (scheme == "https" && isXHost(uri.host)) return false
    val external = Intent(Intent.ACTION_VIEW, uri).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(external) }
    return true
}

internal fun destroyWebView(view: WebView) {
    runCatching {
        view.stopLoading()
        view.setOnTouchListener(null)
        view.removeJavascriptInterface("XBBridge")
        view.loadUrl("about:blank")
        view.clearHistory()
        view.removeAllViews()
        view.destroy()
    }
}
