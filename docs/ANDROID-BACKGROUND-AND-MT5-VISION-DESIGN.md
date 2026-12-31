# POVERTY KILLER — Android background operation and MT5 vision design

Status: implementation specification only. This repository currently has no Android application module, Gradle wrapper/build files, AndroidManifest.xml, MainActivity, or Android service classes. Nothing in this document claims that phone-side background operation has been implemented or tested.

## Goals

- Keep AI Vision and Robot as independent modes with independent start/stop controls and health states.
- Let the owner leave POVERTY KILLER and use other apps while an explicitly started monitoring session remains active.
- Let the Robot engine continue without needing the MT5 screen, including while the display is off, subject to Android, network, broker, and device limits.
- Keep DEMO-only execution until separately authorized.
- Never silently restart trading after a user stop, force-stop, crash, reboot, or uncertain reconnect.

## AI Vision: MT5 screen capture

### Intended lifecycle

1. User opens POVERTY KILLER and taps Start AI Vision.
2. Android's system MediaProjection consent UI is shown. The user explicitly approves capture.
3. A foreground service starts with a persistent notification identifying active MT5 screen capture.
4. The service receives MediaProjection frames and samples a frame on the 150-second AI schedule (with a small configurable freshness check between scheduled analyses).
5. Frames are downscaled/cropped in memory to the EUR/USD chart region, validated for symbol/timeframe/visible chart freshness, and processed without writing screenshot files to shared or app storage.
6. The service sends only the minimum necessary visual input/derived observations to the protected AI backend. API credentials stay server-side.
7. Temporary image buffers are released after processing. Logs must not contain screenshots, credentials, or account secrets.
8. If capture ends, permission is revoked, MT5 is no longer visible, the chart is obscured, or data is stale, AI decisions become WAIT and new AI orders are blocked until the user restores a verified chart.

### Visibility boundary

MediaProjection captures the device display, not another app's hidden internal data. The AI can read MT5 while MT5 is actually visible in the captured display. To let the owner use other apps, the preferred arrangement is MT5 in a supported floating/pop-up window that remains visible while the owner uses another app. If MT5 is fully covered, closed, minimized, or the display is locked and the chart is not visible, reliable chart reading is not available. A normal Android screenshot/recording app cannot bypass this restriction.

Screen capture requires explicit user consent and can be stopped by Android or the user. Android versions impose additional foreground-service and MediaProjection lifecycle requirements. The service must handle revocation and stop cleanly; it must not attempt to bypass system consent.

### Resource controls

- Sample one still frame per scheduled AI analysis, not continuous video upload.
- Prefer local crop/resize and OCR/chart extraction before any AI image upload.
- Bound image dimensions, memory buffers, processing time, network retries, and AI spend.
- No permanent screenshot files, Gallery entries, or Downloads entries.
- A failed or ambiguous chart parse must produce WAIT, never a guessed price or trade.
- AI Vision must not share its screen-capture service with Robot.

## Robot: screen-independent background engine

Robot must use its own prepared market-data feed and strategy engine; it must never depend on MT5 screen capture or AI Vision being active.

### Intended Android lifecycle (only if the Robot engine is actually hosted on-device)

- Run a user-started foreground service with a persistent notification and clear Stop control.
- Use a bounded partial wake lock only while required work is active; release it on every stop/error path.
- Use one authenticated, reconnecting market-data connection with backoff and heartbeat rather than repeated full-history polling.
- Persist session state, last processed market event/candle, order idempotency keys, daily risk counters, and last confirmed broker order state.
- On connectivity loss, stale data, broker disconnection, invalid account identity, or uncertain order status, stop creating new orders and reconcile before resuming.
- Never assume an order failed merely because the HTTP/socket response timed out; query/reconcile by idempotency key before retrying.
- Do not automatically restart trading after force-stop, reboot, user stop, or app data reset without an explicit owner action.

A foreground service improves the chance of continuing while the app UI is backgrounded or the display is off; it is not a guarantee of uninterrupted operation. Android can stop services, the user can force-stop the app, the phone can shut down, the network can fail, and manufacturer battery controls can interfere. The actual device must be tested. WorkManager is suitable for deferrable maintenance/reconciliation, not a precise 24/7 trading loop.

## Required Android integration files (not currently present)

- Android Gradle project and wrapper, app module, supported SDK configuration.
- AndroidManifest permissions and declared foreground-service types appropriate to the target SDK.
- MainActivity controls for separate Start/Stop AI Vision and Start/Stop Robot.
- MediaProjection consent flow and dedicated AI Vision foreground service.
- Dedicated Robot foreground service, notification channel, lifecycle and bounded wake-lock handling.
- A persistent state store for service state, timestamps, risk counters and order idempotency.
- Secure backend API client with no embedded AI or broker secrets.
- UI health indicators: capture permission, MT5 visibility, last frame time, last AI analysis, network, broker DEMO verification, Robot heartbeat, and explicit pause reason.

The exact manifest service types and permissions must be selected against the app's actual target SDK and current Android rules when the Android project is available. Do not copy a generic manifest blindly.

## Isolation rules

- Do not modify the Robot strategy rules as part of AI Vision work.
- AI Vision consumes MT5 visual observations; it does not run Robot signals.
- Robot uses its existing independent prepared-snapshot strategy; it does not call AI and does not require screen capture.
- Both modes may share a protected DEMO-only order execution gateway, but each must carry its own mode identity and idempotency key.
- Stop/health state for one mode must not silently start, stop, or alter the other mode.

## Acceptance tests before enabling automated DEMO orders

### AI Vision
- User consent is requested each time Android requires a new MediaProjection session.
- Start/stop and Android capture revocation are handled cleanly.
- MT5 EUR/USD chart is correctly identified; wrong symbol, hidden chart, stale frame, obscured chart, or parse uncertainty produces WAIT.
- A fresh frame is sampled on the configured 150-second schedule without saving an image file.
- AI result appears in the existing AI Market Reading panel with timestamp and source.
- Leaving the app UI does not stop the service while the MT5 floating window remains visible.
- Covering MT5 or ending capture pauses AI order authorization.
- Test sustained operation for at least 2 hours, then 7 hours, while measuring memory, battery, thermal load, frame freshness and network use.

### Robot
- Strategy unit tests remain unchanged and pass.
- Robot runs independently of AI Vision and MT5 capture.
- Screen off/background operation is tested on the target Samsung phone with the app notification visible.
- Network drop, broker disconnect, process death, force-stop, reboot, and ambiguous order-response tests do not create duplicate orders.
- No automatic trading resumes after an explicit stop or uncertain recovery.
- DEMO identity and risk checks are enforced immediately before each order.

## Current implementation boundary

The Python AI and Robot modules in this repository are decision/adapter logic, not a complete Android background runtime or complete always-on broker connection. The Robot module is a pure strategy evaluator. The AI module currently accepts structured market context; it does not yet accept MT5 screenshots. The Android project and actual backend integration must be supplied/created before these services can be implemented and tested end-to-end.
