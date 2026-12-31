package com.povertykiller.app

import android.app.Application
import com.povertykiller.runtime.BodyRuntimeCoordinator
import com.povertykiller.runtime.PovertyKillerRuntimeInstaller
import com.povertykiller.runtime.RuntimeFeatureEvents

/**
 * Installs the Android body and its in-process Gemini visual/Robot adapters.
 * Gemini automatic actions remain owner-controlled and require a fresh,
 * verified MT5 screen plus the Android Accessibility service.
 */
class PovertyKillerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        BodyRuntimeCoordinator.initialize(this)
        com.povertykiller.runtime.GeminiAutoMode.initialize(this)
        val keyStore = com.povertykiller.runtime.GeminiApiKeyStore(this)
        val memory = com.povertykiller.runtime.GeminiGuidanceMemory(this)
        val ledger = com.povertykiller.runtime.RobotExecutionLedger(this)
        val vision = com.povertykiller.runtime.GeminiVisionFrameProcessor(keyStore, memory, ledger)
        val robot = com.povertykiller.runtime.GeminiScreenRobotRunner(this)
        PovertyKillerRuntimeInstaller.install(
            vision = vision,
            robot = robot,
            events = object : RuntimeFeatureEvents {
                override fun onAiStatus(ready: Boolean, detail: String) {
                    MainActivity.dispatchFromRuntime()
                }
                override fun onRobotStatus(running: Boolean, detail: String) {
                    MainActivity.dispatchFromRuntime()
                }
            }
        )
    }
}
