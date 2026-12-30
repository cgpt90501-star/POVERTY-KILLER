package com.povertykiller.app

import android.app.Application
import com.povertykiller.runtime.PovertyKillerRuntimeInstaller
import com.povertykiller.runtime.RuntimeFeatureEvents
import com.povertykiller.runtime.GeminiApiKeyStore
import com.povertykiller.runtime.GeminiVisionFrameProcessor
import com.povertykiller.runtime.GeminiScreenRobotRunner
import com.povertykiller.runtime.GeminiGuidanceMemory
import com.povertykiller.runtime.RobotExecutionLedger

class PovertyKillerApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        com.povertykiller.runtime.BodyStrategyLibrary.ensureOwnerStrategy(this)

        val gemini = GeminiVisionFrameProcessor(GeminiApiKeyStore(this), GeminiGuidanceMemory(this), RobotExecutionLedger(this))
        PovertyKillerRuntimeInstaller.install(
            vision = gemini,
            robot = GeminiScreenRobotRunner(this),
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
