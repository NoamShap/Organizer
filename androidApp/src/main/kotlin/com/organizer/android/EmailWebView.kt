package com.organizer.android

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Shows an email's HTML the way Gmail does (layout, colours, inline pictures).
 * Locked down: no JavaScript, no file or content access, nothing stored. Pictures from the internet
 * stay blocked until the user taps Show images (they can tell the sender the mail was opened).
 * Tapping a link opens it in the browser, outside the app.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EmailWebView(html: String, showRemoteImages: Boolean, modifier: Modifier, openLink: (String) -> Unit) {
    val page = """
        <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
        <style>body{margin:12px;word-wrap:break-word;overflow-wrap:anywhere} img{max-width:100%;height:auto}
        table{max-width:100%}</style></head><body>$html</body></html>
    """.trimIndent()
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.databaseEnabled = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.setSupportZoom(true)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        openLink(request.url.toString()); return true
                    }
                }
            }
        },
        update = { w ->
            w.settings.blockNetworkImage = !showRemoteImages
            w.settings.blockNetworkLoads = !showRemoteImages
            val key = page.hashCode() * 31 + if (showRemoteImages) 1 else 0
            if (w.tag != key) {
                w.tag = key
                w.loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
            }
        },
    )
}
