# POVERTY KILLER Android runtime integration

This folder contains the Android runtime services used by the `:app` module. The app includes these sources through `app/build.gradle.kts` and wires the Gemini vision processor from its `Application` class.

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

Gemini image analysis is connected directly behind the vision port. This does
not connect a broker API or execute orders. The Robot is wired to Gemini's visual action plan through Android Accessibility.
Gemini may request one visible tap, swipe, or focused-field text entry per fresh
screen observation. The Robot verifies that the MT5 app is foregrounded and
that both Gemini's visual assessment and visible accessibility text identify a
DEMO/Practice account before acting. After each action, a later screen
observation is required to inspect the visible outcome. No MT5 broker API,
MQL5 EA, or external execution gateway is used.


## Gemini agent session

The Android Gemini vision adapter now sends each fresh EUR/USD chart frame with a
bounded, in-memory text history of recent AI observations. Gemini chooses its
own analysis focus and can request another supported timeframe or explain what
it wants observed next. The capture service samples every 15 seconds. AI
readiness expires when no accepted fresh observation arrives within 45 seconds.
This is a repeated observe-reason-plan cycle, not a permanently running model.

The Android Robot uses the visible MT5 screen as its only operating surface.
Gemini proposes the next UI action and Android Accessibility performs that
action only while MT5 is foregrounded and a DEMO/Practice label is visible to
both Gemini and the accessibility text reader. The following screenshot is
used to inspect the visible order state; a tap alone is never treated as proof
of an order. This is UI-driven operation, not a broker API or EA integration.
