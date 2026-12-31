package com.povertykiller.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.text.InputType
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import com.povertykiller.runtime.Mt5VisionCaptureService
import com.povertykiller.runtime.PovertyKillerRuntimeStatus
import com.povertykiller.runtime.RobotBackgroundService
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private lateinit var dashboard: WebView
    private lateinit var launchView: PremiumLaunchView
    private lateinit var visionPermissionFlow: com.povertykiller.runtime.Mt5VisionPermissionFlow
    private lateinit var geminiKeyStore: com.povertykiller.runtime.GeminiApiKeyStore
    private lateinit var geminiProcessor: com.povertykiller.runtime.GeminiVisionFrameProcessor
    private val geminiExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        activeActivity = this
        geminiKeyStore = com.povertykiller.runtime.GeminiApiKeyStore(this)
        geminiProcessor = com.povertykiller.runtime.GeminiVisionFrameProcessor(geminiKeyStore)
        window.statusBarColor = Color.rgb(7, 10, 12)
        window.navigationBarColor = Color.rgb(7, 10, 12)

        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE

        visionPermissionFlow = com.povertykiller.runtime.Mt5VisionPermissionFlow(this) { granted, message ->
            val detail = JSONObject()
                .put("permissionGranted", granted)
                .put("message", message)
            publishDashboardEvent("pk:connection-status", detail.toString())
            if (!granted) dispatchRuntimeStatus()
        }

        dashboard = WebView(this).apply {
            setBackgroundColor(Color.rgb(7, 10, 12))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            addJavascriptInterface(DashboardBridge(), "PovertyKillerAndroid")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (::launchView.isInitialized) launchView.dismiss()
                }
                override fun onReceivedError(view: WebView?, request: android.webkit.WebResourceRequest?, error: android.webkit.WebResourceError?) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true && ::launchView.isInitialized) {
                        launchView.showLoadError { dashboard.reload() }
                    }
                }
            }
            webChromeClient = WebChromeClient()
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
        }

        val appRoot = FrameLayout(this)
        appRoot.setBackgroundColor(Color.rgb(7, 8, 10))
        appRoot.addView(dashboard, FrameLayout.LayoutParams(-1, -1))
        launchView = PremiumLaunchView(this)
        appRoot.addView(launchView, FrameLayout.LayoutParams(-1, -1))
        setContentView(appRoot)

        if (savedInstanceState == null || dashboard.restoreState(savedInstanceState) == null) {
            dashboard.loadUrl("file:///android_asset/index.html")
        }

        dashboard.postDelayed({
            dispatchRuntimeStatus()
            if (intent?.action == ACTION_START_FROM_OVERLAY) DashboardBridge().startSession()
        }, 350)
    }

    fun publishDashboardEvent(eventName: String, detailJson: String): Boolean {
        val allowedEvents = setOf(
            "pk:connection-status",
            "pk:disconnect",
            "pk:connection-error",
            "pk:runtime-status",
            "pk:ai-analysis-update",
            "pk:automatic-status",
            "pk:manual-order-result",
            "pk:gemini-test-result"
        )
        if (eventName !in allowedEvents || !::dashboard.isInitialized) return false

        val safeDetail = try {
            JSONObject(detailJson).toString()
        } catch (_: Exception) {
            return false
        }

        val safeName = JSONObject.quote(eventName)
        runOnUiThread {
            if (::dashboard.isInitialized && !isFinishing) {
                dashboard.evaluateJavascript(
                    "window.dispatchEvent(new CustomEvent($safeName,{detail:$safeDetail}));",
                    null
                )
            }
        }
        return true
    }

    private fun runtimeJson(): JSONObject {
        val state = PovertyKillerRuntimeStatus.snapshot()
        val blockers = JSONArray()
        state.blockers().forEach(blockers::put)

        return JSONObject()
            .put("androidBridgeReady", state.androidBridgeReady)
            .put("visionProcessorConfigured", state.visionProcessorConfigured)
            .put("robotRunnerConfigured", state.robotRunnerConfigured)
            .put("captureActive", state.captureActive)
            .put("chartIdentityVerified", state.chartIdentityVerified)
            .put("symbol", state.symbol)
            .put("timeframe", state.timeframe)
            .put("visionReady", state.visionReady)
            .put("robotRunning", state.robotRunning)
            .put("canStartAutomatic", state.canStartAutomatic)
            .put("aiMessage", state.aiMessage)
            .put("aiDecision", state.aiDecision)
            .put("aiConfidence", state.aiConfidence)
            .put("aiRationale", state.aiRationale)
            .put("requestedTimeframe", state.requestedTimeframe)
            .put("robotMessage", state.robotMessage)
            .put("blockers", blockers)
    }

    private fun maybeStartPendingRobot() {
        val prefs = getSharedPreferences("poverty_killer_settings", MODE_PRIVATE)
        if (!prefs.getBoolean("robot_start_pending", false)) return
        com.povertykiller.runtime.GeminiAutoMode.setEnabled(this, true)
        try {
            val intent = Intent(this, RobotBackgroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
            prefs.edit().putBoolean("robot_start_pending", false).apply()
            publishDashboardEvent(
                "pk:automatic-status",
                JSONObject().put("running", true)
                    .put("message", "Robot body started independently. Screen recording and local eyes are active; Gemini visual analysis is enabled and will WAIT when evidence is insufficient.")
                    .toString()
            )
        } catch (error: Exception) {
            com.povertykiller.runtime.GeminiAutoMode.setEnabled(this, false)
            publishDashboardEvent(
                "pk:automatic-status",
                JSONObject().put("running", false)
                    .put("message", "Robot could not start: ${error.javaClass.simpleName}")
                    .toString()
            )
        }
    }

    fun dispatchRuntimeStatus() {
        maybeStartPendingRobot()
        if (!::dashboard.isInitialized) return
        val detail = runtimeJson().toString()
        publishDashboardEvent("pk:runtime-status", detail)
        val state = PovertyKillerRuntimeStatus.snapshot()
        publishDashboardEvent(
            "pk:automatic-status",
            JSONObject()
                .put("running", state.robotRunning)
                .put("message", state.robotMessage)
                .toString()
        )
        publishDashboardEvent(
            "pk:ai-analysis-update",
            JSONObject()
                .put("verified", state.visionReady)
                .put("decision", if (state.visionReady) state.aiDecision else "WAIT")
                .put("confidence", if (state.visionReady) state.aiConfidence else 0.0)
                .put("rationale", state.aiRationale)
                .put("requestedTimeframe", state.requestedTimeframe)
                .put("message", state.aiMessage)
                .toString()
        )
    }


    private fun openGeminiKeyDialog() {
        val input = EditText(this).apply {
            hint = "Paste Gemini API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
            setSelectAllOnFocus(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Connect Gemini AI")
            .setMessage("Your key is encrypted with Android Keystore and stays on this phone. Do not share it.")
            .setView(input)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("SAVE KEY") { _, _ ->
                try {
                    geminiKeyStore.save(input.text?.toString().orEmpty())
                    publishDashboardEvent("pk:gemini-test-result",
                        JSONObject().put("success", true)
                            .put("message", "Gemini API key saved securely on this phone.").toString())
                } catch (error: Exception) {
                    publishDashboardEvent("pk:gemini-test-result",
                        JSONObject().put("success", false)
                            .put("message", error.message ?: "Could not save Gemini API key.").toString())
                }
                input.text?.clear()
            }
            .show()
    }

    inner class DashboardBridge {

        @JavascriptInterface
        fun openGeminiKeyDialog(): String {
            runOnUiThread { this@MainActivity.openGeminiKeyDialog() }
            return JSONObject().put("ok", true).put("message", "Opening secure key entry.").toString()
        }

        @JavascriptInterface
        fun getGeminiStatus(): String = JSONObject()
            .put("configured", geminiKeyStore.hasKey())
            .put("model", com.povertykiller.runtime.GeminiVisionFrameProcessor.MODEL)
            .put("message", if (geminiKeyStore.hasKey()) "API key saved securely on this phone." else "Gemini API key has not been added.")
            .toString()

        @JavascriptInterface
        fun testGeminiConnection(): String {
            if (!geminiKeyStore.hasKey()) {
                return JSONObject().put("ok", false).put("message", "Add your Gemini API key first.").toString()
            }
            geminiExecutor.execute {
                try {
                    val message = geminiProcessor.testConnection()
                    publishDashboardEvent("pk:gemini-test-result",
                        JSONObject().put("success", true).put("message", message).toString())
                } catch (error: Exception) {
                    publishDashboardEvent("pk:gemini-test-result",
                        JSONObject().put("success", false)
                            .put("message", error.message ?: "Gemini connection test failed.").toString())
                }
            }
            return JSONObject().put("ok", true).put("pending", true)
                .put("message", "Testing a real Gemini API request.").toString()
        }


        @JavascriptInterface
        fun startGeminiBodyTraining(): String =
            com.povertykiller.runtime.GeminiBodyTrainingEngine.start(this@MainActivity, geminiKeyStore).toString()

        @JavascriptInterface
        fun stopGeminiBodyTraining(): String =
            com.povertykiller.runtime.GeminiBodyTrainingEngine.stop(this@MainActivity).toString()

        @JavascriptInterface
        fun getGeminiBodyTrainingStatus(): String =
            com.povertykiller.runtime.GeminiBodyTrainingEngine.status(this@MainActivity).toString()

        @JavascriptInterface
        fun getRuntimeStatus(): String = runtimeJson().toString()

        @JavascriptInterface
        fun getOverlayStatus(): String {
            val allowed = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this@MainActivity)
            val enabled = getSharedPreferences("poverty_killer_settings", MODE_PRIVATE)
                .getBoolean("overlay_enabled", false)
            return JSONObject().put("permissionGranted", allowed)
                .put("enabled", enabled && allowed).put("requested", enabled).toString()
        }

        @JavascriptInterface
        fun setOverlayEnabled(enabled: Boolean): String {
            val prefs = getSharedPreferences("poverty_killer_settings", MODE_PRIVATE)
            prefs.edit().putBoolean("overlay_enabled", enabled).apply()
            if (!enabled) {
                stopService(Intent(this@MainActivity, com.povertykiller.runtime.OverlayControlService::class.java))
                return JSONObject().put("ok", true).put("enabled", false)
                    .put("message", "Floating control disabled.").toString()
            }
            if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this@MainActivity)) {
                return try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:$packageName")))
                    JSONObject().put("ok", true).put("permissionRequired", true)
                        .put("message", "Allow display over other apps. Return here; the floating ball will appear automatically.").toString()
                } catch (error: Exception) {
                    prefs.edit().putBoolean("overlay_enabled", false).apply()
                    JSONObject().put("ok", false)
                        .put("message", "Could not open overlay permission: ${error.javaClass.simpleName}").toString()
                }
            }
            return try {
                startService(Intent(this@MainActivity, com.povertykiller.runtime.OverlayControlService::class.java))
                JSONObject().put("ok", true).put("enabled", true)
                    .put("message", "Floating control enabled.").toString()
            } catch (error: Exception) {
                JSONObject().put("ok", false).put("message", "Floating control could not start: ${error.javaClass.simpleName}").toString()
            }
        }

        @JavascriptInterface
        fun getBodyTradingModes(): String {
            val modes = com.povertykiller.runtime.BodyTradingModes.snapshot(this@MainActivity)
            return JSONObject()
                .put("scalpingEnabled", modes.scalpingEnabled)
                .put("professionalEnabled", modes.professionalEnabled)
                .put("usesExistingRobotBehaviour", modes.usesExistingRobotBehaviour)
                .put("message", "Optional Robot-only modes. Gemini and the main Robot session are independent.")
                .toString()
        }

        @JavascriptInterface
        fun setBodyTradingMode(mode: String, enabled: Boolean): String {
            val selected = when (mode.trim().lowercase()) {
                "scalping" -> com.povertykiller.runtime.BodyTradingMode.SCALPING
                "professional" -> com.povertykiller.runtime.BodyTradingMode.PROFESSIONAL
                else -> return JSONObject().put("ok", false).put("message", "Unknown Robot trading mode.").toString()
            }
            return try {
                val snapshot = com.povertykiller.runtime.BodyTradingModes.setEnabled(this@MainActivity, selected, enabled)
                JSONObject()
                    .put("ok", true)
                    .put("scalpingEnabled", snapshot.scalpingEnabled)
                    .put("professionalEnabled", snapshot.professionalEnabled)
                    .put("usesExistingRobotBehaviour", snapshot.usesExistingRobotBehaviour)
                    .put("message", if (snapshot.usesExistingRobotBehaviour) {
                        "Optional modes are off. Existing Robot behaviour is unchanged."
                    } else {
                        "Optional Robot mode selection saved. The main Robot session and Gemini remain independent."
                    })
                    .toString()
            } catch (error: Exception) {
                JSONObject().put("ok", false)
                    .put("message", "Could not save Robot mode: ${error.javaClass.simpleName}.").toString()
            }
        }

        @JavascriptInterface
        fun startSession(): String {
            if (!com.povertykiller.runtime.Mt5RobotAccessibilityService.isEnabled(this@MainActivity)) {
                return try {
                    runOnUiThread {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                    JSONObject().put("ok", true).put("permissionRequired", true)
                        .put("message", "Enable Poverty Killer under Android Accessibility settings, return here, then tap START again.").toString()
                } catch (error: Exception) {
                    JSONObject().put("ok", false)
                        .put("message", "Could not open Accessibility settings: ${error.javaClass.simpleName}").toString()
                }
            }
            getSharedPreferences("poverty_killer_settings", MODE_PRIVATE)
                .edit().putBoolean("robot_start_pending", true).apply()
            if (PovertyKillerRuntimeStatus.snapshot().captureActive) {
                runOnUiThread { maybeStartPendingRobot() }
                return JSONObject().put("ok", true).put("active", true)
                    .put("message", "Robot screen recording, local eyes and hands are connected. Gemini automatic analysis is enabled and will WAIT when its evidence is insufficient.").toString()
            }
            return try {
                runOnUiThread { visionPermissionFlow.request() }
                JSONObject().put("ok", true).put("pending", true)
                    .put("message", "Approve Android screen recording. Robot body will start independently; Gemini visual analysis will also start after permission is granted.").toString()
            } catch (error: Exception) {
                getSharedPreferences("poverty_killer_settings", MODE_PRIVATE)
                    .edit().putBoolean("robot_start_pending", false).apply()
                com.povertykiller.runtime.GeminiAutoMode.setEnabled(this@MainActivity, false)
                JSONObject().put("ok", false)
                    .put("message", "Could not start observation: ${error.javaClass.simpleName}").toString()
            }
        }

        @JavascriptInterface
        fun stopSession(): String {
            com.povertykiller.runtime.GeminiAutoMode.setEnabled(this@MainActivity, false)
            getSharedPreferences("poverty_killer_settings", MODE_PRIVATE)
                .edit().putBoolean("robot_start_pending", false).apply()
            return try {
                runOnUiThread {
                    visionPermissionFlow.stop()
                    stopService(Intent(this@MainActivity, RobotBackgroundService::class.java).apply {
                        action = RobotBackgroundService.ACTION_STOP
                    })
                }
                JSONObject().put("ok", true).put("message", "Stop requested. Robot screen recording and body service are shutting down.").toString()
            } catch (error: Exception) {
                JSONObject().put("ok", false)
                    .put("message", "Could not stop the session: ${error.javaClass.simpleName}").toString()
            }
        }

        @JavascriptInterface
        fun connectEverything(): String {
            val state = PovertyKillerRuntimeStatus.snapshot()
            if (!state.captureActive) {
                runOnUiThread {
                    try {
                        visionPermissionFlow.request()
                    } catch (error: Exception) {
                        publishDashboardEvent(
                            "pk:connection-error",
                            JSONObject()
                                .put("message", "Could not request Android screen permission: ${error.javaClass.simpleName}")
                                .toString()
                        )
                    }
                }
            }
            val updated = PovertyKillerRuntimeStatus.snapshot()
            val bodyConnected = updated.captureActive && com.povertykiller.runtime.Mt5RobotAccessibilityService.isConnected()
            return JSONObject()
                .put("ok", true)
                .put("connected", bodyConnected)
                .put("message", if (bodyConnected) "System B body eyes and hands are connected. Gemini worker remains separate." else "Approve screen capture and enable the Poverty Killer Accessibility service. Gemini is not required for the body.")
                .put("status", runtimeJson())
                .toString()
        }

        @JavascriptInterface
        fun startAutomatic(): String {
            val state = PovertyKillerRuntimeStatus.snapshot()
            if (!state.canStartAutomatic) {
                val bodyBlockers = mutableListOf<String>()
                if (!state.captureActive) bodyBlockers += "Start Android screen capture first."
                if (!com.povertykiller.runtime.Mt5RobotAccessibilityService.isConnected()) bodyBlockers += "Enable and connect the Poverty Killer Accessibility service."
                return JSONObject()
                    .put("ok", false)
                    .put("running", false)
                    .put("message", bodyBlockers.joinToString(" "))
                    .toString()
            }

            com.povertykiller.runtime.GeminiAutoMode.setEnabled(this@MainActivity, true)
            return try {
                val intent = Intent(this@MainActivity, RobotBackgroundService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
                getSharedPreferences("poverty_killer_settings", MODE_PRIVATE)
                    .edit().putBoolean("robot_start_pending", false).apply()
                JSONObject()
                    .put("ok", true)
                    .put("running", false)
                    .put("message", "System B body start request accepted. Local eyes and hands will run without Gemini; no trading orders are enabled in this body-only phase.")
                    .toString()
            } catch (error: Exception) {
                com.povertykiller.runtime.GeminiAutoMode.setEnabled(this@MainActivity, false)
                JSONObject()
                    .put("ok", false)
                    .put("running", false)
                    .put("message", "Robot service could not start: ${error.javaClass.simpleName}")
                    .toString()
            }
        }

        @JavascriptInterface
        fun stopAutomatic(): String {
            com.povertykiller.runtime.GeminiAutoMode.setEnabled(this@MainActivity, false)
            getSharedPreferences("poverty_killer_settings", MODE_PRIVATE)
                .edit().putBoolean("robot_start_pending", false).apply()
            return try {
                stopService(
                    Intent(this@MainActivity, RobotBackgroundService::class.java).apply {
                        action = RobotBackgroundService.ACTION_STOP
                    }
                )
                JSONObject()
                    .put("ok", true)
                    .put("running", false)
                    .put("message", "Robot stop requested.")
                    .toString()
            } catch (error: Exception) {
                JSONObject()
                    .put("ok", false)
                    .put("message", "Robot stop failed: \${error.javaClass.simpleName}")
                    .toString()
            }
        }

        @JavascriptInterface
        fun stopMt5Reading(): String {
            return try {
                visionPermissionFlow.stop()
                JSONObject().put("ok", true).put("message", "MT5 screen reading stop requested.").toString()
            } catch (error: Exception) {
                JSONObject().put("ok", false).put("message", "Could not stop MT5 reading: \${error.javaClass.simpleName}").toString()
            }
        }

        @JavascriptInterface
        fun setRisk(stopLoss: String, takeProfit: String): String {
            val sl = stopLoss.toDoubleOrNull()
            val tp = takeProfit.toDoubleOrNull()
            if (sl == null || tp == null || !sl.isFinite() || !tp.isFinite() ||
                sl <= 0.0 || tp <= 0.0 || sl == tp
            ) {
                return JSONObject()
                    .put("ok", false)
                    .put("message", "Stop Loss and Take Profit must be positive, valid and different.")
                    .toString()
            }

            getSharedPreferences("poverty_killer_settings", MODE_PRIVATE)
                .edit()
                .putString("stop_loss", sl.toString())
                .putString("take_profit", tp.toString())
                .apply()

            return JSONObject()
                .put("ok", true)
                .put("message", "Stop Loss and Take Profit saved on this device. No order was sent.")
                .toString()
        }

        @JavascriptInterface
        fun prepareManualRequest(side: String, lotText: String, stopLossText: String, takeProfitText: String): String {
            val normalizedSide = side.trim().uppercase()
            val lot = lotText.toDoubleOrNull()
            val sl = stopLossText.toDoubleOrNull()
            val tp = takeProfitText.toDoubleOrNull()

            val reason = when {
                normalizedSide != "BUY" && normalizedSide != "SELL" -> "Only BUY or SELL is accepted."
                lot == null || !lot.isFinite() || lot <= 0.0 -> "Enter a valid lot size."
                sl == null || tp == null || !sl.isFinite() || !tp.isFinite() || sl <= 0.0 || tp <= 0.0 ->
                    "Set valid Stop Loss and Take Profit values first."
                else -> "Manual order preparation is not connected to a trusted market-data and DEMO account provider. No order was sent."
            }

            return JSONObject()
                .put("ok", false)
                .put("accepted", false)
                .put("message", reason)
                .put("executionAuthorized", false)
                .toString()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_START_FROM_OVERLAY) {
            dashboard.post { DashboardBridge().startSession() }
        }
    }

    override fun onResume() {
        super.onResume()
        val prefs = getSharedPreferences("poverty_killer_settings", MODE_PRIVATE)
        val overlayRequested = prefs.getBoolean("overlay_enabled", false)
        val overlayAllowed = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
        if (overlayRequested && overlayAllowed) {
            try { startService(Intent(this, com.povertykiller.runtime.OverlayControlService::class.java)) } catch (_: Exception) { }
        } else if (!overlayRequested) {
            stopService(Intent(this, com.povertykiller.runtime.OverlayControlService::class.java))
        }
        if (::dashboard.isInitialized) {
            dispatchRuntimeStatus()
            dashboard.post { dashboard.evaluateJavascript("window.pkRefreshOverlay && window.pkRefreshOverlay();", null) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::dashboard.isInitialized) dashboard.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Android API")
    override fun onBackPressed() {
        if (::dashboard.isInitialized && dashboard.canGoBack()) dashboard.goBack()
        else super.onBackPressed()
    }

    override fun onDestroy() {
        if (activeActivity === this) activeActivity = null
        geminiExecutor.shutdownNow()
        if (::dashboard.isInitialized) {
            dashboard.removeJavascriptInterface("PovertyKillerAndroid")
            dashboard.stopLoading()
            dashboard.loadUrl("about:blank")
            dashboard.removeAllViews()
            dashboard.destroy()
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START_FROM_OVERLAY = "com.povertykiller.action.START_FROM_OVERLAY"

        @Volatile
        private var activeActivity: MainActivity? = null

        @JvmStatic
        fun dispatchFromRuntime() {
            val activity = activeActivity ?: return
            activity.runOnUiThread {
                if (!activity.isFinishing) activity.dispatchRuntimeStatus()
            }
        }
    }
}
