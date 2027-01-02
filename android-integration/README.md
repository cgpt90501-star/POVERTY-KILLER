# Android integration module

This source set is compiled into the app module and contains the Android body and its runtime adapters.

## Current components

- MediaProjection capture service with bounded in-memory frame buffer.
- ML Kit local OCR and Accessibility-based visible-screen text/actions.
- persistent Gemini Live video-frame processor and screen-action runner.
- Movable floating control service with pause/resume controls.
- Local memory, learning records, execution ledger and deterministic strategy evaluators.

## Current completion boundary

The Gemini Live visual path is connected in the application installer. It uses the existing MediaProjection recording stream and sends timestamped JPEG video frames over a persistent Live WebSocket. It still requires a valid on-device API key, a successful Live session, fresh visible MT5 frames and enabled Accessibility for actions.

The local strategy evaluators accept completed OHLC evidence, but the live screen-observation path does not yet build complete verified multi-timeframe OHLC history or invoke the evaluators in an independent automatic trading loop. OCR observations and a single visible price are not a substitute for candle history.

The Python strategy/manual/AI modules are not wired into this Android runtime. No broker API, MQL5 EA, cTrader integration or external order gateway is used.

## Android constraints

MediaProjection requires user consent and can be revoked. Accessibility gesture dispatch may be cancelled and is not proof of a successful MT5 action. Verify each requested action from a later fresh screen observation. No continuous 24/7 behavior is guaranteed.
