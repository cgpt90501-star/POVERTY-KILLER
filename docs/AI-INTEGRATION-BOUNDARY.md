# POVERTY KILLER — AI integration boundary

## Clean separation

POVERTY KILLER is an independent application. Its AI provider is intentionally
unselected and unconfigured in this build. No provider credentials, model
selection, prompt, or AI implementation are carried over from another app.

The Android MT5 observation pipeline, dashboard, Robot service, and manual
controls remain separate from the AI provider. A future provider must implement
the app's provider-neutral decision contract and consume only verified,
fresh MT5 chart observations.

## Safety boundary

- The AI may propose BUY, SELL, or WAIT and request additional chart views.
- The deterministic risk gate validates proposals; it does not invent signals
  or replace the AI's market judgement.
- The Robot is a separate execution component and must not treat a proposal or
  risk-gate acceptance as proof that an order was submitted.
- DEMO identity, fresh evidence, risk limits, broker preflight, and actual MT5
  confirmation are required before any execution can be reported.
- Missing AI provider or missing evidence means WAIT and automatic trading
  remains blocked.

## What remains in this reset

The existing compact dashboard, Android screen-capture permission flow,
background Robot scaffolding, manual controls, and deterministic safety gate
are retained. Only the previous provider/brain implementations and their
provider-specific tests and documentation are removed.
