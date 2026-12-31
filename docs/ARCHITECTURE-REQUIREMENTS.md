# POVERTY KILLER — architecture requirements and current boundary

## User-selected architecture

- MetaTrader 5 on Android is the visible trading surface.
- Android MediaProjection is the eyes; Android Accessibility is the hands.
- Gemini is the visual reasoning worker and owns its configured account/risk protections.
- The local Robot strategy engine is a separate deterministic decision-maker. It must use independently extracted and validated market evidence, not Gemini's BUY/SELL result.
- Manual actions remain owner-initiated.
- No broker API, MQL5 EA, cTrader API, or external order gateway is part of this project.

## Shared Android runtime responsibilities

- One user-approved MediaProjection session with explicit lifecycle and revocation handling.
- A bounded in-memory frame buffer and controlled OCR/visual sampling.
- One Accessibility command router with target, freshness and idempotency checks.
- A durable execution ledger and fresh-screen verification before reporting an action as successful.
- Separate status and pause/resume lifecycle for capture, Gemini visual analysis, local Robot observation and floating controls.
- The dashboard reads cached runtime state; it must not trigger high-frequency screen or market polling.

## Local Robot evidence contract

The local evaluator consumes completed, timestamped OHLC candles for the required timeframes plus current price, spread and other explicitly validated evidence. It returns a signal candidate or WAIT. It never invents missing candles and never treats OCR text as a price feed without unambiguous labels and freshness checks.

## Current implementation status

- Android app, dashboard, floating overlay, capture service, local OCR, Accessibility service, Gemini visual processor and visible-action runner are present.
- Local deterministic strategy code is present, but the live background service does not yet assemble full validated candle evidence or call the strategy engine in an independent decision loop.
- Python manual/Robot/AI decision modules are present as standalone modules; they are not integrated with the Android MT5 runtime or an execution gateway.
- Physical-device overlay and MT5 end-to-end verification remain outstanding.

This document describes the current intended design and does not claim that the incomplete integrations are finished.
