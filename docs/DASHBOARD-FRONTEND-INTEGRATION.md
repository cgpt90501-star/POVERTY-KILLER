# Dashboard and Android runtime integration

## Current dashboard

The Android dashboard is app/src/main/assets/index.html. dashboard-code/index.html is its maintained copy; the automated dashboard test requires both files to remain identical.

The current screen is a compact session/status interface with settings and floating-oval controls. Preserve the existing black-and-gold BOT B appearance. Do not restore obsolete broker dashboard panels or add unrelated UI.

## Native bridge

MainActivity exposes the DashboardBridge methods used by the page, including:
- getRuntimeStatus / startSession / stopSession
- connectEverything / startAutomatic / stopAutomatic
- getOverlayStatus / setOverlayEnabled
- Gemini key setup and connection test
- optional Robot mode preferences

A JavaScript request is not proof that a service started. The native runtime publishes pk:runtime-status, pk:automatic-status, pk:ai-analysis-update and connection/error events after checking its own state.

## Execution boundary

The dashboard does not read hidden MT5 data and does not submit broker API orders. Gemini visual analysis may direct visible MT5 actions through Android Accessibility when owner-enabled. The Robot execution ledger and a later fresh MT5 screen observation must verify the result. A button tap, bridge return value or Accessibility gesture acceptance is not an executed trade.

## Trading-system separation

- MT5 is the visible trading surface.
- Android MediaProjection and OCR provide screen observations.
- Gemini is the visual reasoning worker and owns the account/risk protections assigned by the owner.
- The local Robot strategy engine is separate and must use its own validated OHLC evidence; it is not yet connected to a complete live candle-data builder.
- Python strategy and manual-order modules remain standalone and are not an Android MT5 execution service.
- No cTrader, broker API, MQL5 EA or external execution gateway is part of the current project.

## No-fake-status rules

- Do not label Gemini connected merely because its processor object exists. A key must be present and a real connection test must succeed.
- Do not label screen capture active until Android reports an active MediaProjection session.
- Do not label Accessibility connected until the service is enabled and connected.
- Do not label Robot strategy running merely because the Robot background service is doing OCR.
- Do not report a trade as successful without fresh visible MT5 confirmation.
