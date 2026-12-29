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
         * The app currently has no Android-side implementation of the Python
         * AI processor or the Robot snapshot provider. Keep both ports null
         * until real implementations are connected. This is intentional:
         * a dashboard or screen-capture service must never be mistaken for
         * a functioning AI engine or a market-data source.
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
