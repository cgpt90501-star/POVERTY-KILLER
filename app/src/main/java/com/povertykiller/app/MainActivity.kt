package com.povertykiller.app

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.graphics.Color
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var dashboard: WebView

    /**
     * Native connector entry point for validated dashboard events.
     * This is a transport seam only; it does not connect to a broker or execute orders.
     */
    fun publishDashboardEvent(eventName: String, detailJson: String): Boolean {
        val allowedEvents = setOf(
            "pk:connection-status", "pk:disconnect", "pk:connection-error",
            "pk:market-update", "pk:engine-status", "pk:ai-analysis-update",
            "pk:manual-order-result"
        )
        if (eventName !in allowedEvents || !::dashboard.isInitialized) return false
        val safeDetail = try {
            JSONObject(detailJson).toString()
        } catch (_: Exception) {
            return false
        }
        val safeName = JSONObject.quote(eventName)
        runOnUiThread {
            if (::dashboard.isInitialized) {
                dashboard.evaluateJavascript(
                    "window.dispatchEvent(new CustomEvent($safeName,{detail:$safeDetail}));",
                    null
                )
            }
        }
        return true
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(7, 10, 12)
        window.navigationBarColor = Color.rgb(7, 10, 12)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        dashboard = WebView(this).apply {
            setBackgroundColor(Color.rgb(7, 10, 12))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
        }
        setContentView(dashboard)
        if (savedInstanceState == null) dashboard.loadUrl("file:///android_asset/index.html")
        else dashboard.restoreState(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        dashboard.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Android API")
    override fun onBackPressed() {
        if (::dashboard.isInitialized && dashboard.canGoBack()) dashboard.goBack()
        else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::dashboard.isInitialized) {
            dashboard.stopLoading()
            dashboard.loadUrl("about:blank")
            dashboard.removeAllViews()
            dashboard.destroy()
        }
        super.onDestroy()
    }
}
