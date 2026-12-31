# POVERTY KILLER

POVERTY KILLER is an Android companion that operates MetaTrader 5 through the visible MT5 screen. The project keeps the existing compact BOT B dashboard and separates local Android functions, Gemini visual reasoning, and the local Robot strategy engine.

## Current runtime

- **Android eyes:** A user-approved MediaProjection session captures the visible display. Frames are held in a bounded in-memory rolling buffer; no video is written to Gallery or Downloads.
- **Local screen reading:** ML Kit OCR reads sampled frames and records visible MT5 text. OCR text is not automatically verified OHLC market data.
- **Android hands:** The Accessibility service can issue visible-screen gestures to MT5. Android accepting a gesture is not proof that MT5 completed the requested action.
- **Gemini visual path:** The Gemini frame processor analyses separately scheduled still frames. The Gemini screen runner may issue visible MT5 actions when automatic mode or an approved task is active. A durable execution ledger and later fresh visual evidence are used to verify actions.
- **Floating control:** The overlay provides movable controls to start, pause, resume and inspect the runtime. Its real touch behavior still requires testing on the target phone.
- **Local Robot strategy:** BodyTradingEngine and BodyStrategyEvaluator implement deterministic signal assessment for supplied, validated OHLC evidence. The current background observation service does not yet assemble complete verified H4/H1/M15 (and optional M1/M5) candle evidence or invoke this engine in a live independent trading loop. Therefore independent local automatic trading is not complete.
- **Python engines:** The Python Robot, manual and AI risk modules are standalone decision/preparation components. They are not connected to an Android MT5 order executor or broker API in this project.

## Trading and integration boundaries

- MT5 is the visible trading application. Do not add broker APIs, MQL5 EAs, cTrader, or external order gateways.
- Gemini is responsible for its configured visual analysis and its own account/risk protections. The local Robot strategy must remain independent of Gemini when its evidence path is completed.
- The local strategy engine returns signal assessments only; it does not execute trades.
- Missing, stale, obscured or ambiguous screen evidence must result in WAIT.
- A successful APK build proves compilation and packaging, not physical overlay behavior, MT5 execution, strategy profitability or uninterrupted background operation.
- Never report a trade as successful from a tap or Accessibility acceptance alone. Require fresh visible MT5 confirmation.

## Build and verification

The canonical workflow is .github/workflows/Poverty Killer.yml. It runs Python integration/contract tests, Android unit tests, compiles the debug APK, verifies the APK file and uploads the artifact.

See SYSTEM_B_BODY_SPEC.md and docs/ANDROID-BACKGROUND-AND-MT5-VISION-DESIGN.md for the detailed implementation boundary and outstanding work.
