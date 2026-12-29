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
  submit the image directly to the Google Gemini API over HTTPS using the user-entered key encrypted with Android Keystore, update the existing AI Market
  Reading panel, and reject uncertain/covered/stale charts as WAIT.
- **Robot** is a separate foreground service. It never receives screen images
  and never calls AI. The host's `runRobotCycle()` must prepare a fresh
  RobotSnapshot, call the existing RobotTradingEngine, and use the protected
  DEMO-only execution gateway with idempotency and reconciliation.

## Required app wiring

1. Copy the Kotlin package into the Android app source set.
2. In the app's `Application.onCreate()`, call
   `PovertyKillerRuntimeInstaller.install(vision = ..., robot = ..., events = ...)`.
   The new `ConnectedPovertyKillerRuntimeHost` routes screen frames only to
   `VisionFrameProcessor` and Robot ticks only to `RobotCycleRunner`. It clears
   the in-memory JPEG byte array after synchronous processing and rejects
   overlapping work. If a port is null, that feature reports unavailable and
   takes no trading action. Do not put broker credentials or OpenAI keys in
   this Android app.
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

## Current completion boundary and intentionally deferred integrations

The two Android services now have a concrete in-process host bridge and
separate typed ports. This connects the service callbacks to the correct
feature-specific handlers without coupling AI vision to Robot. The bridge is
ready for the app layer to install local implementations.

Gemini image analysis is now connected as a direct provider behind the vision port. This does not connect a broker API or execute orders. The Robot provider remains intentionally unconfigured until an independently verified DEMO market-data and execution integration exists. The repository still
has no Android Gradle app module, Application class, or Activity, so the
permission flow and installer cannot yet be invoked by real app buttons, and
there is no Android build/test result. The actual local `VisionFrameProcessor`
and `RobotCycleRunner` implementations must be supplied by the future app
runtime; until then each service safely reports that its handler is not
configured. Do not represent this source drop as a tested APK or a running
trading system.
