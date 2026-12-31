# Gemini integration boundary

## Role separation

Gemini is the visual reasoning worker. It receives separately scheduled still frames from the user-approved Android screen-capture session, analyses the visible MT5 chart, and may propose a WAIT or a visible-screen action. The Android runner is responsible for routing permitted actions through Accessibility and recording their outcomes.

The local Robot strategy is separate. It must calculate its own signal from independently extracted, verified candle evidence. It must not treat a Gemini decision as local strategy evidence.

## Execution truth

- A Gemini proposal is not an executed order.
- An Accessibility dispatch accepted by Android is not proof of an MT5 action.
- A fresh subsequent screen observation must verify the expected visible result.
- An unresolved or uncertain command blocks new actions.
- Missing API credentials, stale frames, unverified chart identity or ambiguous screen state must produce WAIT/no action.

## Account and risk responsibility

Gemini owns the account/risk protections assigned to it by the owner. Do not add a second set of account-protection rules to the local Robot strategy as part of unrelated integration work. The local strategy may validate only the evidence and strategy-specific conditions it needs to form a signal.

## Current integration boundary

PovertyKillerApplication installs GeminiVisionFrameProcessor and GeminiScreenRobotRunner. The API key is encrypted with Android Keystore on the device. The app must still verify that a key exists and that a real Gemini API request succeeds; object installation alone does not establish provider connectivity.

The local Robot engine is implemented as a signal evaluator but is not yet connected to a live verified candle-evidence builder. No broker API, MQL5 EA, cTrader integration or external order gateway is used.
