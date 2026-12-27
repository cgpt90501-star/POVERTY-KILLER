# Dashboard frontend integration contract

The dashboard frontend is `dashboard-code/index.html`. It is a dependency-free responsive browser UI. It has no broker connection, AI model, robot strategy or direct order capability. It never invents live readings.

## Events emitted by the dashboard

- `pk:engine-toggle`: `{ engine: "ai" | "robot", enabled: boolean }`. This is a user request only, not proof that an engine started.
- `pk:lot-change`: `{ lot: number }`.
- `pk:risk-settings`: `{ stopLoss: number, takeProfit: number, lot: number }`.
- `pk:manual-order-request`: `{ requestId, side, lot, stopLoss, takeProfit, symbol, referencePrice }`. The dashboard creates a unique `requestId` for each user submission; the trusted backend must retain it for idempotency and reuse it on retries. The current UI intentionally reports that this request is not sent because no trusted order-execution bridge exists. A future bridge must return a separately verified broker order result; never show success merely because this event fired.

A trusted backend must independently validate DEMO account identity, permission, symbol, market state, lot limits, SL/TP direction and distance, daily risk limits, duplicate-order idempotency, and strategy authorization. Never accept UI checks as a replacement for server-side checks.

## Events consumed by the dashboard

### Market update

Send one prepared update from the shared cached/streaming market-data gateway. All fields are optional and must be real, validated values. Example schema:

```js
window.dispatchEvent(new CustomEvent("pk:market-update", {
  detail: {
    symbol: "EUR/USD",
    bid: 1.08000,
    ask: 1.08012,
    digits: 5,
    spreadPips: 1.2,
    rsi: 52.4,
    maWhite: 1.07980,
    maYellow: 1.07950,
    buyStrength: 78,
    sellStrength: 22,
    signal: "BUY",
    session: "London",
    timeframe: "M15",
    trend: "Bullish"
  }
}));
```

- `bid` and `ask` must be positive and bid must not exceed ask.
- `spreadPips` is specifically in pips; do not pass a raw price difference under this name.
- RSI must be between 0 and 100.
- Buy/sell strength values must be between 0 and 100. The UI normalizes their ratio to 100%.
- `signal` must be an explicit engine-produced `BUY`, `SELL`, or `NEUTRAL`. Pressure values alone must never be represented as an order signal.
- Do not send sample values from this document to a live UI; they illustrate the data contract only.

### Verified connection status

```js
window.dispatchEvent(new CustomEvent("pk:connection-status", {
  detail: { connected: true, environment: "DEMO", accountVerified: true }
}));
```

The dashboard shows DEMO CONNECTED only when all three fields match. A disconnect or unverified state clears displayed live values and blocks manual order requests.

## No-fake-data and execution boundaries

- Missing values display as an em dash or waiting state, never a hard-coded market reading.
- The upper BUY/SELL cards display only explicit engine signals.
- The strength bar starts empty, not at a misleading 50/50.
- Screen redraws do not trigger broker requests.
- The frontend has no polling timer and no third-party JavaScript dependency.
- Manual order requests are not orders until a trusted backend accepts them and cTrader confirms execution.
- AI/Robot toggle events are requests only; the backend must confirm actual engine state separately.

## Operating constraints

- Initial instrument: EUR/USD.
- DEMO only during development and testing.
- LIVE execution disabled unless the owner separately and explicitly authorizes it.
- One shared cTrader connection and market-data gateway for all three modes.
- Cache historical candles, use incremental/streaming updates, calculate indicators locally, and rate-limit event-driven AI analysis.
- Keep OAuth secrets, access/refresh tokens and broker passwords out of the APK, HTML, repository, screenshots and logs.

## AI analysis report displayed in Market Data Info

The existing Market Data Info panel also renders the latest AI report. The backend may dispatch:

```js
window.dispatchEvent(new CustomEvent("pk:ai-analysis-update", {
  detail: {
    decision: "WAIT", // BUY | SELL | WAIT
    summary: "Evidence-based explanation of the current market read.",
    setupStrength: "moderate",
    entry: null,
    stopLoss: null,
    takeProfit: null,
    suggestedLot: null,
    nextAction: "Wait for a clearer setup.",
    invalidation: "The current market read is invalid if ...",
    analysedAt: "2026-12-26T12:00:00Z",
    source: "OpenAI AI engine",
    status: "LATEST"
  }
}));
```

All values above are illustrative only. The dashboard displays the report; it does not authorize an order. BUY/SELL displayed here are analysis proposals only. Manual BUY/SELL still require the manual order path and server-side checks. Never populate the panel with fabricated or stale data. On a new AI run, the backend should send a fresh report; on disconnect it should mark the report stale or clear it.

## Live dashboard v2 event contract

The polished dashboard starts in CONNECTING / AI WAITING. It never labels itself connected until a trusted native service publishes a verified DEMO identity. Android now exposes a native publishDashboardEvent(eventName, detailJson) entry point for a future trusted connector. It accepts only approved event names and JSON objects. This is a transport seam, not a broker connector; no cTrader session or order executor is implemented by this bridge.

### Connection status

All fields are required for connected state: connected=true, environment=DEMO, accountVerified=true, symbol=EURUSD.

### Market update

Required quote fields: symbol=EURUSD, timeframe=M15, observedAt (ISO timestamp), positive bid and ask with bid <= ask. RSI and moving averages must be calculated from real EUR/USD M15 candles by the trusted data service; do not send illustrative values. Optional real readings: digits, spreadPips, rsi, maWhite, maYellow, buyStrength, sellStrength, session, timeframe and trend.

The dashboard rejects a market update unless DEMO identity is verified, the symbol is EUR/USD, the quote is valid, and observedAt is within 5 seconds. A local 5-second freshness check clears expired readings; it does not poll the broker. The native connector must publish updates from its shared validated cache/stream. Never send placeholder values.

### Confirmed engine and order states

- pk:engine-status: engine=ai or robot; state=STARTING, RUNNING, STOPPED or ERROR. A button tap only requests a state change; this event confirms it.
- pk:ai-analysis-update: must include a fresh ISO analysedAt and decision BUY, SELL or WAIT. Reports older than five minutes are ignored.
- pk:manual-order-result: requestId and status CONFIRMED, REJECTED or PENDING. Only a trusted broker response may send CONFIRMED.
- pk:disconnect / pk:connection-error: immediately clear live readings and block order requests.

The frontend is a presentation and interaction layer. Server-side risk checks, DEMO-only authorization, cTrader execution, duplicate protection and broker confirmation remain mandatory and are not supplied by this UI bridge.

## Instrument correction

The dashboard and manual request path are EUR/USD only (`EURUSD`). The supplied reference artwork is used for its visual layout; its printed symbol label is not the trading instrument. A trusted service must publish only EUR/USD DEMO quotes and M15-derived indicators. Live trading remains unavailable until that service and broker confirmation path are implemented.
