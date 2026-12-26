# Dashboard frontend integration contract

The dashboard frontend is at `dashboard-code/index.html`. It is a dependency-free, responsive browser UI. It makes local controls work, but it does not itself connect to cTrader, run an AI model, implement the robot strategy, or send broker orders.

## Events emitted by the dashboard

### Engine toggle
The dashboard emits `pk:engine-toggle` on `window`:

```js
{ engine: "ai" | "robot", enabled: true | false }
```

A future trusted application/backend bridge may listen to this event. The backend must independently verify the account is DEMO, connection state, user authorization, strategy configuration, and risk limits before enabling automation.

## Events consumed by the dashboard

### Market update
Dispatch `pk:market-update` with a single prepared update from the shared cached market-data gateway:

```js
window.dispatchEvent(new CustomEvent("pk:market-update", {
  detail: {
    symbol: "EUR/USD",
    bid: 1.08000,
    ask: 1.08012,
    spread: 1.2,
    rsi: 52.4,
    maWhite: 1.07980,
    maYellow: 1.07950,
    buyStrength: 78,
    sellStrength: 22,
    session: "London",
    timeframe: "M15",
    trend: "Bullish"
  }
}));
```

Values must come from real broker data and locally calculated indicators. Do not fabricate market updates. Strength values are normalized by the UI to a 100% total.

### Connection status
Dispatch `pk:connection-status`:

```js
window.dispatchEvent(new CustomEvent("pk:connection-status", {
  detail: { connected: true }
}));
```

Only set connected=true after the cTrader DEMO session and account identity have been verified.

## Order execution boundary

The BUY/SELL buttons currently validate that SL and TP are set, then clearly report that no order was sent because no execution bridge exists yet. Do not change this into a simulated success message. The next integration must add a secure, authenticated order-request bridge and broker-confirmation handling. All orders must pass server-side risk checks and idempotency protection. Never put OAuth client secrets, access tokens, refresh tokens, or broker passwords in this HTML or the Android APK.

## Operating constraints

- Initial instrument remains EUR/USD.
- DEMO only for development and testing.
- LIVE execution remains disabled until the owner explicitly authorizes it.
- One shared cTrader connection and one shared market-data gateway for Manual, AI, and Robot.
- Cache historical candles, process incremental/streaming updates, calculate indicators locally, and never poll the broker because the dashboard rerendered.
- AI analysis is event-driven and rate-limited; no continuous screenshot/candle requests.
- The frontend has no polling loop and no third-party JavaScript dependencies.
