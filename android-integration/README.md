# POVERTY KILLER Android runtime

This module contains the independent Android body for System B.

## Separation

- **System A — Isaac Brainy Formation and Control:** owner-level controller, to be connected separately.
- **System B — Android body:** local screen capture, rolling frame memory, OCR, Accessibility hands, voice, memory, strategy catalog, and local evidence evaluator.
- **Gemini worker:** source adapters are preserved but intentionally not activated by the body-only application build.

## Body operation

1. The owner grants Android MediaProjection permission to capture the visible display.
2. The capture service stores up to 60 timestamped JPEG frames / 8 MiB in a rolling in-memory buffer at up to 5 frames per second. It is not an MP4 file and is cleared when capture stops.
3. On-device ML Kit OCR reads the latest frames. It records screen observations locally and can detect simple visible text conditions.
4. Android Accessibility is the body's hands. It can tap, swipe, enter text into a focused field, and click visible text. A gesture being accepted is not proof that MT5 completed the intended action; a later screen check is required.
5. The voice service routes spoken commands to BodyCommandController, which can open installed apps, read visible text, save owner instructions and lessons, recall lessons, and list strategy templates.
6. BodyLearningEngine stores lessons and explicitly recorded outcomes. It reports performance from DEMO outcomes; it does not silently rewrite owner rules.
7. BodyStrategyEvaluator accepts completed H4/H1/M15 OHLC evidence, checks the configured EUR/USD trend, structure, retest, candle, RSI, ATR, session, spread, news and daily-risk conditions, and returns BUY/SELL signal candidates or WAIT. It has no order-execution capability.

## Permissions and Android limits

- MediaProjection requires a fresh user approval and can be revoked by Android.
- Accessibility must be enabled by the owner in Android settings.
- Voice requires microphone and speech-recognition permission/service availability.
- Foreground service and notification requirements depend on Android version.
- Android battery management may pause or stop background work. This is not a guarantee of uninterrupted 24/7 operation.

## Current boundaries

- The body-only application installs no Gemini vision processor or Gemini Robot runner. Gemini source adapters remain available for a later, explicit connection.
- The live screen OCR path does not yet turn chart pixels into verified OHLC candle series. Until that parser is implemented and tested, the local strategy evaluator cannot issue a live market assessment from the screen.
- The 15 strategy templates are research records, not 15 completed or validated algorithms.
- No broker API, MQL5 EA, external execution gateway, or live account is used.
- No automatic order placement is enabled in this body-only phase.

See the repository's SYSTEM_B_BODY_SPEC.md for the complete body foundation description.
