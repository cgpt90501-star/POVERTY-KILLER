package com.povertykiller.app

import android.app.Application
import com.povertykiller.runtime.PovertyKillerRuntimeInstaller
import com.povertykiller.runtime.RuntimeFeatureEvents
import com.povertykiller.runtime.GeminiApiKeyStore
import com.povertykiller.runtime.GeminiVisionFrameProcessor

class PovertyKillerApplication : Application() {

    override fun onCreate() {
        super.onCreate()

        /*
         * Gemini vision is connected through a provider-specific processor.
         * Its API key is entered by the user and encrypted with Android Keystore.
         * The Robot snapshot provider remains null until an independently
         * verified DEMO market-data and execution integration exists.
         */
        PovertyKillerRuntimeInstaller.install(
            vision = GeminiVisionFrameProcessor(GeminiApiKeyStore(this)),
            robot = null,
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
