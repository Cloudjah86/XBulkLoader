package com.xbulkloader.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Target of scan_bridge.js. Called on the WebView's JavaBridge thread. */
class ScanJsBridge(private val onMessage: (String) -> Unit) {
    @JavascriptInterface
    fun postMessage(raw: String?) {
        if (raw != null) onMessage(raw)
    }
}

private fun loadBridgeScript(context: Context): String =
    context.assets.open("scan_bridge.js").bufferedReader(Charsets.UTF_8).use { it.readText() }

private val X_ORIGINS = setOf(
    "https://x.com",
    "https://*.x.com",
    "https://twitter.com",
    "https://*.twitter.com",
)

@SuppressLint("SetJavaScriptEnabled")
private fun createScanWebView(
    context: Context,
    startUrl: String,
    bridgeScript: String,
    bridge: ScanJsBridge,
    onPageFinished: (String) -> Unit,
    onMainFrameError: () -> Unit,
): WebView {
    val view = WebView(context)
    configureXWebView(view, context)
    view.addJavascriptInterface(bridge, "XBBridge")

    var documentStartInjected = false
    if (runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) }.getOrDefault(false)) {
        documentStartInjected = runCatching {
            WebViewCompat.addDocumentStartJavaScript(view, bridgeScript, X_ORIGINS)
            true
        }.getOrDefault(false)
    }

    view.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val uri = request?.url ?: return false
            return interceptExternalUri(uri, context)
        }

        @Deprecated("Deprecated in Java")
        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
            val uri = url?.let(Uri::parse) ?: return false
            return interceptExternalUri(uri, context)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            if (!documentStartInjected && url != null) {
                view?.evaluateJavascript(bridgeScript, null)
            }
            if (url != null) onPageFinished(url)
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?,
        ) {
            super.onReceivedError(view, request, error)
            if (request?.isForMainFrame == true) onMainFrameError()
        }
    }
    view.loadUrl(startUrl)
    return view
}

/**
 * Hidden-but-active WebView that loads the account's media page. It captures
 * GraphQL responses via scan_bridge.js and can be made visible when X asks
 * for a login or confirmation.
 */
@Composable
fun ScanWebView(
    handle: String,
    reloadToken: Int,
    showPage: Boolean,
    onBridgeMessage: (String) -> Unit,
    onPageFinished: (String) -> Unit,
    onMainFrameError: () -> Unit,
    onWebViewChanged: (WebView?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bridgeScript = remember { loadBridgeScript(context) }
    val startUrl = remember(handle) { "https://x.com/${handle.removePrefix("@")}/media" }
    val latestOnBridge = rememberUpdatedState(onBridgeMessage)
    val latestOnPageFinished = rememberUpdatedState(onPageFinished)
    val latestOnError = rememberUpdatedState(onMainFrameError)
    val bridge = remember {
        ScanJsBridge { raw -> latestOnBridge.value(raw) }
    }

    val webView = remember(handle) {
        createScanWebView(
            context = context,
            startUrl = startUrl,
            bridgeScript = bridgeScript,
            bridge = bridge,
            onPageFinished = { url -> latestOnPageFinished.value(url) },
            onMainFrameError = { latestOnError.value() },
        )
    }

    DisposableEffect(webView) {
        onWebViewChanged(webView)
        onDispose {
            onWebViewChanged(null)
            destroyWebView(webView)
        }
    }

    LaunchedEffect(reloadToken) {
        if (reloadToken > 0) {
            webView.stopLoading()
            webView.loadUrl(startUrl)
        }
    }

    AndroidView(
        factory = { webView },
        modifier = modifier,
        update = { view ->
            view.alpha = if (showPage) 1f else 0f
            view.setOnTouchListener { _, _ -> !showPage }
            view.isFocusable = showPage
            view.isFocusableInTouchMode = showPage
        },
    )
}
