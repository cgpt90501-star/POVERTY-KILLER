# POVERTY KILLER

POVERTY KILLER is being rebuilt as two separate systems under the owner's control.

## System A — Isaac Brainy Formation and Control

The owner-level controller. It will coordinate the project and later assign work to the Gemini worker.

## System B — Upgraded Android Body

The Android body is built independently of Gemini. It provides:

- User-approved MT5 screen capture and a bounded rolling frame buffer.
- On-device screen text recognition.
- Android Accessibility hands for permitted visible-screen actions.
- Local voice commands and spoken replies.
- Durable owner, observation, and learning memory.
- A structured trading-strategy research catalog.
- A local evidence-based EUR/USD strategy evaluator that returns BUY, SELL, or WAIT when complete verified candle evidence is supplied.

## Gemini worker

Gemini adapters are preserved in the repository but are not activated in the body-only build. They can be connected later through the runtime interfaces after the body foundation is verified.

## Operating boundaries

- MT5 is the visible trading surface. No broker API, MQL5 Expert Advisor, or external execution gateway is introduced in this body phase.
- Screen capture requires Android permission and cannot read a hidden or covered MT5 window.
- The rolling frame buffer is temporary phone memory, not an MP4 recording.
- OCR text is not automatically verified OHLC market data.
- Strategy templates are not proof of profitability. The body must collect measured DEMO results before a strategy can be reviewed.
- No live trading is enabled by this body foundation.

See [SYSTEM_B_BODY_SPEC.md](SYSTEM_B_BODY_SPEC.md) for the implementation details and current completion boundary.
