# Android background operation and MT5 vision — implementation status

## Current design

POVERTY KILLER uses MT5 as the visible trading application. Android MediaProjection supplies visible screen frames, ML Kit OCR supplies local text observations, Android Accessibility supplies visible-screen actions, Gemini supplies visual reasoning, and a separate local Robot strategy engine is available for deterministic analysis when complete candle evidence is supplied.

### Capture and local observation

- Mt5VisionCaptureService starts only after Android screen-capture consent.
- The service runs as a media-projection foreground service and captures the visible display.
- BodyScreenRecordingBuffer keeps a bounded rolling sequence in memory only.
- The Robot's BodyScreenTextRecognizer reads sampled frames locally. This OCR stream is for visible text and local watch conditions; it is not a reliable historical OHLC feed.
- Gemini receives separate still frames through ConnectedPovertyKillerRuntimeHost and GeminiVisionFrameProcessor.
- Covering or leaving the MT5 chart makes visual evidence unsuitable. The system must wait rather than infer hidden market data.

### Visible MT5 actions

- GeminiScreenRobotRunner consumes accepted Gemini results and creates RobotInstruction values.
- RobotInstructionRouter validates target package, instruction age, normalized coordinates and action type.
- Mt5RobotAccessibilityService dispatches visible gestures.
- RobotExecutionLedger records dispatch and waits for a later fresh screenshot/visual result before treating an action as verified.
- A completed Android gesture is not proof that an MT5 order opened, modified or closed.

### Floating control and background services

- OverlayControlService owns the movable floating control and its panels.
- RobotBackgroundService owns local OCR observation and its bounded wake lock.
- Mt5VisionCaptureService owns the MediaProjection session and separate Gemini still-frame schedule.
- Pause/resume should preserve a still-valid capture session; if Android revokes or destroys it, the user must approve a new session.
- The Android system may restrict or terminate background work. A foreground service is not a 24/7 guarantee.

## Local Robot strategy gap

BodyTradingEngine and BodyStrategyEvaluator are deterministic and consume BodyMarketEvidence with completed OHLC candles. The current live Robot background path does not yet assemble this evidence from the MT5 chart and does not call the evaluator in a recurring local strategy loop. It therefore does not yet operate as an independent local auto-trader. Do not substitute Gemini's decisions for local Robot evidence or claim this connection is complete.

A valid completion requires a tested extraction method for symbol, timeframe, completed OHLC history, price and spread, plus all strategy inputs required by the evaluator. If the visible MT5 chart cannot expose those values unambiguously, the local Robot must remain WAIT. No broker API, MQL5 EA, cTrader connection or external execution gateway is permitted by this design.

## Android platform requirements

The app currently targets SDK 35 and declares the MediaProjection foreground-service permission and type. Android requires explicit user consent for each new MediaProjection session; Android 14+ also restricts reuse of projection tokens and repeated virtual-display creation. The service must handle revocation and stop cleanly.

Accessibility gestures require canPerformGestures in the Accessibility service metadata. Android can cancel an in-progress gesture; the app must verify the resulting MT5 screen rather than equating dispatch with success.

## Acceptance checks still required on the target phone

- Floating bubble appears over MT5, drags in all directions, docks correctly, opens panels, scrolls and dismisses.
- Pause/resume works without a new consent prompt while the same projection session remains alive; revoked sessions request consent again.
- MT5 foreground identity and chart symbol/timeframe are confirmed before visual actions.
- Tap/swipe/text actions are checked against a later fresh screen.
- Local strategy evidence extraction is tested against known candles and returns WAIT on any ambiguity.
- Sustained background tests measure memory, battery, thermal load and capture freshness on the actual Samsung device.

## Verification

The canonical GitHub Actions workflow runs source tests and Android compilation/package verification. A successful workflow is not a substitute for the device acceptance checks above.
