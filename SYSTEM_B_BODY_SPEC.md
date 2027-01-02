# POVERTY KILLER — SYSTEM B: ANDROID BODY

## System responsibilities

System B is the Android body: screen capture, local OCR, Accessibility hands, floating controls, voice interfaces, local memory and deterministic strategy components. Gemini is a separate visual reasoning worker connected through the Android runtime. The local Robot strategy is intended to remain independent of Gemini.

## Implemented components

1. **Eyes:** Mt5VisionCaptureService uses Android MediaProjection after user consent. It stores a bounded rolling sequence of JPEG frames in memory and supplies scheduled timestamped JPEG video frames from that same recording stream to the persistent Gemini Live WebSocket.
2. **Local sight reading:** BodyScreenTextRecognizer uses ML Kit OCR. RobotBackgroundService samples the rolling buffer and passes visible text to BodyRuntimeCoordinator. OCR observations are not a verified candle feed.
3. **Hands:** Mt5RobotAccessibilityService and RobotInstructionRouter provide visible MT5 taps, swipes and text actions. The execution ledger records dispatch and later verification states. Gesture acceptance is not MT5 success.
4. **Gemini visual worker:** PovertyKillerApplication installs GeminiVisionFrameProcessor, which uses a persistent Gemini Live WebSocket for scheduled video-frame input, and GeminiScreenRobotRunner. Gemini actions require fresh accepted screen evidence and owner-enabled automatic mode or a pending owner task. The runner holds new actions while a previous command remains unresolved.
5. **Floating control:** OverlayControlService hosts the movable PK bubble, control centre, activity monitor, owner instructions and Gemini conversation. Start/pause/resume paths must keep the Gemini mode and capture/Robot service lifecycle consistent.
6. **Memory and learning:** BodyMemoryStore, BodyLearningEngine, GeminiGuidanceMemory, and RobotExecutionLedger have separate local persistence roles.
7. **Local strategy:** BodyTradingEngine and BodyStrategyEvaluator calculate deterministic assessments from validated completed OHLC candles. The evaluator includes the existing strategy rules and emits BUY/SELL signal candidates or WAIT only. It never dispatches orders.

## Known incomplete integration

- The live background Robot observation path currently performs OCR and local watch-condition detection. It does not construct a complete BodyMarketEvidence object from verified H4/H1/M15 OHLC history and does not call BodyRuntimeCoordinator.assessMarket() in its trading loop.
- MT5 screen OCR cannot be treated as historical OHLC data merely because it finds a price, symbol or timeframe. The local strategy must remain WAIT until a reliable chart-data extraction path is implemented and validated.
- The Python engines are not wired into the Android runtime or a visible MT5 order execution path.
- Physical device tests are still required for the floating overlay, MediaProjection lifecycle, Accessibility actions and MT5 chart operation.
- Gemini API-key presence and successful API connectivity must be verified on the device; a configured processor object alone does not prove a working Gemini connection.

## Operating boundaries

- MT5 is the visible trading surface. No broker API, MQL5 EA, cTrader integration or external order gateway.
- Gemini owns its configured visual analysis and account/risk protections. Do not duplicate those protections as new local Robot rules.
- Local Robot strategy logic remains deterministic and independent; it must not borrow Gemini decisions as its own market evidence.
- Missing, stale, covered or ambiguous evidence means WAIT.
- Android may revoke MediaProjection, stop services, restrict background work or cancel Accessibility gestures. No 24/7 guarantee is made.
- Never report an order as successful without a fresh visible MT5 confirmation.

## Verification boundary

Automated tests and a successful Android build prove only the assertions they execute, plus compilation and packaging. They do not prove physical touch behavior, actual MT5 order placement, live strategy operation or profitability.
