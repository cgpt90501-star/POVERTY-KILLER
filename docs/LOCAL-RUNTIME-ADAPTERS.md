# Local runtime adapters — Stage 1

This stage adds local orchestration adapters without enabling any external
broker or paid AI connection.

## Components

- `engine/runtime/robot_cycle_runner.py`: receives a prepared Robot snapshot
  from a caller-owned cache, validates timestamp/freshness, evaluates at most
  once per completed M15 candle, and returns a candidate. It never polls a
  broker, uses screenshots, calls AI, or submits an order.
- `engine/runtime/manual_request_adapter.py`: maps dashboard manual-order
  event details into the existing manual safety engine. The trusted backend
  must supply `ManualBrokerContext`; browser data cannot supply account,
  quote, margin, or broker permissions. A stable `requestId` is mandatory.
  This adapter prepares a plan only.
- `engine/runtime/ai_report_adapter.py`: converts an existing `AIResult`
  into the dashboard's report payload. It does not call an AI provider or
  authorize execution.

## Safety and connection boundary

All adapters fail closed when required inputs are absent or invalid. The
Robot runner is independent of AI and screen capture. The manual adapter does
not send orders. AI reports explicitly include `executionAuthorized: false`.
No cTrader API, broker credentials, paid AI credentials, or live trading are
introduced by this stage.

## Remaining external work

The shared market-data provider, account/permission verification, independent
server-side risk gate, order executor, durable order journal, actual MT5 image
analysis/AI provider, and Android application module remain separate work.
They must be integrated and tested before any DEMO order can be sent.
