# POVERTY KILLER — SYSTEM B: BODY FOUNDATION

## Role separation

- System A: Isaac Brainy Formation and Control. It is the owner-level controller and is a separate future integration.
- System B: Android body. It owns local screen capture, rolling frame memory, on-device OCR, Android Accessibility actions, voice input/output, durable memory, and a strategy research catalog.
- Gemini: worker brain. Gemini adapters remain in source, but the body-only build does not activate them. A later integration can connect Gemini through the existing typed runtime interfaces.

## Body components in this build

1. **Eyes:** Android MediaProjection captures the visible device display with user consent. A bounded rolling sequence stores up to 60 JPEG frames / 8 MiB in phone memory. The capture stream is sampled at up to 5 frames per second. It is not an MP4 file and cannot see a hidden or covered MT5 window.
2. **Local sight reading:** ML Kit OCR reads visible screen text from the rolling frame sequence. Text observations are stored locally with duplicate suppression.
3. **Hands:** Android Accessibility provides visible tap, swipe, text-entry, and semantic click interfaces. Android acceptance is not proof that the intended screen action succeeded; the body records a later screen check.
4. **Voice:** Android speech recognition and text-to-speech support local spoken commands. Commands include opening apps, reading visible screen text, saving owner instructions, saving lessons, recalling lessons, and listing strategy templates.
5. **Memory:** BodyMemoryStore keeps a bounded local activity memory. BodyLearningEngine separately stores up to 1,000 lessons and 1,000 measured strategy outcomes.
6. **Strategy knowledge:** The catalog contains 30 research templates covering trend, breakout/retest, pullback, support/resistance, range, momentum, volatility, session, candle patterns, multi-timeframe alignment, liquidity sweeps, failed breakouts, exhaustion, and news/event filtering. Templates are disabled and unvalidated by default. The existing owner EUR/USD rules remain preserved separately. A local deterministic evaluator now calculates EMA 50/200, RSI 14 and ATR 14 from supplied completed H4/H1/M15 OHLC data and checks trend, five-candle structure, M15 retest, candle confirmation, session, spread, news and daily limits. It emits BUY/SELL signal candidates or WAIT only; it cannot execute orders. The live screen OCR path does not yet extract verified OHLC bars, so the evaluator is an implemented evidence interface, not a claim that live chart parsing is complete.
7. **Learning discipline:** Strategy performance is calculated from explicitly recorded DEMO R outcomes. A strategy can become eligible for review only after at least 30 outcomes, positive expectancy, and profit factor of at least 1.20. This is not automatic promotion; owner approval and forward DEMO validation remain required.

## Safety and capability boundaries

- The body-only build does not connect or activate Gemini.
- The body does not claim to have a complete local candle/OHLC parser. OCR text and screen frames are not automatically reliable market data.
- The 30 strategy templates are a structured knowledge catalog, not 15 live trading algorithms. They are not validated or profitable by declaration.
- No live account, broker API, MQL5 EA, or external order gateway is introduced.
- Android screen capture and Accessibility require user-granted permissions. Android may pause background work or revoke capture.
- No continuous 24/7 guarantee is made.
- No automatic order placement is enabled in this body-only phase. Missing or uncertain market evidence must remain WAIT.

## Build verification

Automated Python contract tests and the Android debug APK build are required after each implementation update. A successful APK build proves compilation and packaging only; it does not prove real-device capture, voice recognition, Accessibility behavior, or trading performance.
