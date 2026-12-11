package com.example.util

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Maintains a single pre-warmed Chromium WebView on main-thread idle so opening
 * any article avoids the 50-120ms main-thread WebView construction spike during
 * navigation transitions.
 */
object WebViewPool {

  private val mainHandler = Handler(Looper.getMainLooper())
  private var spareWebView: WebView? = null
  private var warmUpScheduled = false

  fun warmUpOnIdle(appContext: Context, delayMs: Long = 0L) {
    val applicationContext = appContext.applicationContext
    if (spareWebView != null || warmUpScheduled) return
    warmUpScheduled = true

    val scheduleIdle = Runnable {
      if (spareWebView != null) {
        warmUpScheduled = false
        return@Runnable
      }
      Looper.myQueue().addIdleHandler {
        warmUpScheduled = false
        if (spareWebView == null) {
          runCatching {
            spareWebView = createConfiguredWebView(MutableContextWrapper(applicationContext))
          }
        }
        false
      }
    }

    if (delayMs > 0L) {
      mainHandler.postDelayed(scheduleIdle, delayMs)
    } else {
      mainHandler.post(scheduleIdle)
    }
  }

  fun acquire(hostContext: Context): WebView {
    val existing = spareWebView
    spareWebView = null
    val webView =
      if (existing != null) {
        (existing.context as? MutableContextWrapper)?.baseContext = hostContext
        existing
      } else {
        createConfiguredWebView(MutableContextWrapper(hostContext))
      }
    return webView
  }

  fun releaseAndReplenish(webView: WebView?, appContext: Context) {
    if (webView != null) {
      runCatching {
        webView.stopLoading()
        webView.removeJavascriptInterface("GyanBridge")
        webView.webChromeClient = null
        webView.webViewClient = WebViewClient()
        (webView.parent as? ViewGroup)?.removeView(webView)
        (webView.context as? MutableContextWrapper)?.baseContext = appContext.applicationContext
        webView.loadUrl("about:blank")
        webView.clearHistory()
        webView.destroy()
      }
    }
    // Replenish a clean spare after the pop transition finishes so the next article opens instantly
    warmUpOnIdle(appContext, delayMs = 240L)
  }

  @SuppressLint("SetJavaScriptEnabled")
  private fun createConfiguredWebView(contextWrapper: MutableContextWrapper): WebView =
    WebView(contextWrapper).apply {
      layoutParams =
        ViewGroup.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.MATCH_PARENT,
        )
      setBackgroundColor(AndroidColor.TRANSPARENT)
      isVerticalScrollBarEnabled = true
      isHorizontalScrollBarEnabled = true
      isScrollbarFadingEnabled = true
      scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
      isNestedScrollingEnabled = true
      overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS

      settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        loadsImagesAutomatically = true
        useWideViewPort = true
        loadWithOverviewMode = true
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
        cacheMode = WebSettings.LOAD_DEFAULT
      }
      webChromeClient = WebChromeClient()
    }
}
