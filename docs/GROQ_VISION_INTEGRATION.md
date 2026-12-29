# Groq MT5 Vision Provider

## Implemented server-side adapter

- Module: `engine/ai/groq_vision_provider.py`
- Default vision model: `qwen/qwen3.8-27b`
- API: Groq Chat Completions with an image input and strict JSON schema.
- Secret: `GROQ_API_KEY`, read only from the trusted server environment.
- Optional model override: `GROQ_VISION_MODEL`.
- The provider returns BUY, SELL or WAIT plus chart identity, timeframe, protective price levels, and allowed follow-up timeframe/indicator requests.
- It does not submit, modify, or close orders.

## Runtime connection state

The Android application currently installs no `VisionFrameProcessor` or `RobotCycleRunner`. The Android capture permission flow therefore refuses to start screen capture until a real vision processor is installed. This prevents an apparently active but unobserved screen session and avoids unnecessary battery use.

The Python provider is not yet exposed through a deployed authenticated HTTP service and is not yet wired into the Android runtime. The app must remain AI NOT READY and automatic trading must remain blocked until that end-to-end connection is implemented and verified.

## Image and input handling

- JPEG only; maximum 20 MiB at the provider boundary.
- Rejects stale frames older than 120 seconds.
- Only EUR/USD is accepted; broker suffix `m` is normalized.
- Supported timeframes: M1, M5, M15, M30, H1, H4, D1, W1 and MN1.
- Supported indicator requests are allow-listed in the provider.
- Unverified chart identity, unsupported timeframe, invalid response, or missing protective levels becomes WAIT.
- Screenshots are sent in memory and are not written to disk by this provider.


## AI decision versus deterministic safety

- Groq is the only component allowed to choose BUY, SELL or WAIT.
- `engine/ai/decision_risk_gate.py` is a separate safety validator. It does
  not calculate indicators, generate signals, select direction, or rewrite
  AI prices. It rejects proposals that fail DEMO identity, freshness,
  EUR/USD, broker volume-step, daily-loss, daily-entry, open-position or
  1% equity-risk checks.
- A risk-gate acceptance is not an order submission. A trusted broker
  preflight, DEMO account verification at execution time, idempotent order
  submission, and actual broker confirmation are still required.
- The previous deterministic Robot signal engine is not the authority for
  Groq-mode direction. It must not override or replace a Groq decision.
