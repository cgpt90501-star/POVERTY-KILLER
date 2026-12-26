# POVERTY KILLER

A lightweight cTrader-based trading application. Initial development and verification are DEMO-only. LIVE execution remains disabled unless the owner explicitly authorizes it.

## Upload locations

- `design/dashboard-reference/`: upload the approved dashboard image as `dashboard-reference.png` (JPG/WebP also accepted if extension is retained).
- `dashboard-code/`: upload the dashboard implementation source code, preserving its original extension.
- `docs/`: architecture and implementation requirements.

Never commit passwords, API secrets, access tokens, refresh tokens, or broker credentials.

## Core architecture

Manual execution, AI trading and the rule-based Robot engine remain separate modes. They share one cTrader connection, one market-data gateway, cached historical candles, streaming updates where supported, local indicator calculations, shared risk validation and idempotent order execution. Avoid repeated candle/tick polling and duplicate orders.

Initial instrument: EUR/USD. DEMO only during development and testing. LIVE stays disabled until explicitly authorized.
