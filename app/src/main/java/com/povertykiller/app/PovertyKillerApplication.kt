package com.povertykiller.app

import android.app.Application
import com.povertykiller.runtime.BodyRuntimeCoordinator
import com.povertykiller.runtime.PovertyKillerRuntimeInstaller
import com.povertykiller.runtime.RuntimeFeatureEvents

/**
 * System B is installed as an independent Android body.
 * Gemini adapters remain in the project but are deliberately not activated
 * during this body-only build; System A can connect the worker later.
 */
class PovertyKillerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        BodyRuntimeCoordinator.initialize(this)
        PovertyKillerRuntimeInstaller.install(
            vision = null,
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
