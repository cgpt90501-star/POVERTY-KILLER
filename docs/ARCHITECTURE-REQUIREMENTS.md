# POVERTY KILLER — Architecture requirements

## Three independent trading modes

1. Manual: user-initiated BUY/SELL orders.
2. AI Trading: AI analyses prepared market context and submits orders only when enabled and all risk checks pass.
3. Robot: deterministic, explicitly documented rule-based strategy.

## Shared, lightweight infrastructure

- One authenticated cTrader connection per environment/account session where supported.
- One market-data gateway shared by all three modes; no duplicate subscriptions.
- Historical candle cache; incremental/streaming updates rather than repeated full-history downloads.
- Local indicator calculations from cached data.
- Event-driven, rate-limited AI analysis using compact prepared market context; no continuous screenshot analysis or repeated full candle requests.
- Shared risk validation, order idempotency, order submission and broker confirmation handling.
- Heartbeats, controlled reconnect/backoff, subscription lifecycle management and safe shutdown.
- Dashboard reads cached application state; screen refresh must not trigger broker polling.

## Initial constraints

- Initial instrument: EUR/USD, unless the owner explicitly changes it.
- DEMO only during development and testing.
- LIVE execution disabled unless the owner separately and explicitly authorizes it after DEMO verification.
- Never store credentials or API secrets in the Android app, repository, screenshots or logs.

## Current implementation status

This document records requirements only. It does not claim that broker connectivity, AI, strategy logic, risk controls or order execution have been implemented or tested.
