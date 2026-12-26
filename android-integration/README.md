# POVERTY KILLER Android runtime integration

This folder adds the two Android-side service implementations requested for the
AI MT5 Vision and the independent Robot background runtime. It is source code
for integration into the Android application; this repository still has no
Android Gradle app module, manifest, Activity, or Application class.

## Separation

- **AI MT5 Vision** owns the MediaProjection permission and display frames.
  It samples a fresh display frame every 150 seconds, keeps image bytes in
  memory only, and hands them to `PovertyKillerRuntimeHost.onVisionFrame`.
  The host must crop the MT5 EUR/USD chart, verify symbol/timeframe/freshness,
  submit the image to the protected AI backend, update the existing AI Market
  Reading panel, and reject uncertain/covered/stale charts as WAIT.
- **Robot** is a separate foreground service. It never receives screen images
  and never calls AI. The host's `runRobotCycle()` must prepare a fresh
  RobotSnapshot, call the existing RobotTradingEngine, and use the protected
  DEMO-only execution gateway with idempotency and reconciliation.

## Required app wiring

1. Copy the Kotlin package into the Android app source set.
2. Implement `PovertyKillerRuntimeHost` in the app's Application/service layer
   and assign it to `PovertyKillerRuntime.host` in `Application.onCreate()`.
   Do not put broker credentials or OpenAI keys in this Android app.
3. Merge `ANDROID-MANIFEST-REQUIREMENTS.xml` into the actual app manifest.
4. In the AI screen's `ComponentActivity.onCreate()`, create and retain a
   `Mt5VisionPermissionFlow(this) { granted, message -> ... }`. Call its
   `request()` method only from the Start AI button. It requests notification
   permission on Android 13+, then launches the system MediaProjection consent
   screen. On approval it starts `Mt5VisionCaptureService` with the one-use
   result token. Call `stop()` from the AI Stop control. If permission is
   declined, AI remains stopped and the UI should display the returned message.
   Request notification permission separately before starting the Robot service.
5. Start `RobotBackgroundService` only after the user explicitly enables
   Robot; provide a separate Stop control. Never auto-start after reboot,
   force-stop, crash, or a user stop.
6. Keep the dashboard's existing AI report event and feed it only verified AI
   results from the host. A screen frame by itself is not an AI analysis.

## Important Android and trading safeguards

- MediaProjection requires a fresh user-approved session and may be revoked by
  Android. The service returns to a paused state on revocation.
- The capture is of the visible device display. It cannot read a hidden MT5
  window. Keep MT5 visible in supported pop-up/split-screen mode; if covered,
  locked, stale, or not confidently identified, the AI host must return WAIT.
- No screenshot is written to Gallery, Downloads, or app files by this service.
- The Robot service uses a bounded partial wake lock and a visible notification.
  Android and device battery management can still stop it; this is not a
  guarantee of 24/7 operation.
- Android 14+ uses the `specialUse` foreground-service category for the
  Robot runtime because the other standard categories do not accurately
  describe an ongoing autonomous local engine. Google Play review may require
  justification for this category.
- Neither service can safely place orders by itself. The host must validate
  DEMO identity, current broker state, risk limits, duplicate-order keys and
  uncertain order outcomes before any order is sent.
- AI cadence remains 150 seconds. Robot's 15-second callback is a local
  scheduling opportunity, not permission to poll the broker repeatedly; the
  host must use a cached/streaming feed and only process new market events.

## Current completion boundary

The Android service source and manifest declarations are now present, but
end-to-end connection is not complete until the missing Android app host,
Activity permission flow, backend image endpoint/AI image-input adapter, and
Robot market-feed/execution host are implemented. Do not represent this source
drop as a tested APK or a running trading system.
