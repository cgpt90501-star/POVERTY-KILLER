# POVERTY KILLER Robot Strategy V1.0

Status: deterministic strategy assessment baseline. This is not a profit guarantee and does not itself execute trades.

## Instrument and evidence

- Analyse the instrument currently selected on the visible MT5 chart when its identity and contract metadata are verified.
- H1 is the primary directional timeframe; H4 confirms or may be neutral, but a clearly opposing H4 trend blocks the setup.
- M15 is the entry timeframe.
- Use five completed H1 candles as the initial structure lookback for support/resistance.
- Evaluate once per newly completed M15 candle.
- The current evaluator consumes a caller-supplied BodyMarketEvidence object. The live Android background path does not yet construct a complete verified OHLC series from the MT5 screen, so live local Robot decisions remain unavailable until that evidence path is completed.

## Indicators

- EMA 50 and EMA 200 on H1/H4.
- RSI 14 and ATR 14.
- H1 support/resistance.
- M15 candle confirmation: engulfing, pin bar, or strong directional close with clear rejection.
- RSI BUY range 40-70 (preferred 45-65); SELL range 30-60 (preferred 35-55). RSI is supporting evidence, never a standalone trigger.

## Entry sequence

1. Verify the currently selected MT5 symbol and timeframe from the visible chart.
2. Require fresh completed candle evidence for the required timeframes.
3. Require an approved EAT session and no major-news blackout when that context is supplied.
4. Require H1 trend and EMA alignment; H4 aligned or neutral, never strongly opposing.
5. Require a meaningful H1 resistance break for BUY or support break for SELL.
6. Require at least one completed M15 retest/confirmation candle.
7. BUY requires bullish M15 confirmation and RSI 40-70. SELL requires bearish confirmation and RSI 30-60.
8. Reject chasing price far from EMA 50.
9. Reject entry if there is not enough room for at least 2R before important H1 structure.

## Stops and targets

The existing owner strategy specification is preserved in BodyStrategyLibrary. It uses a structural stop and the owner's configured stop/target rules. Do not silently change the user's configured volume, invent prices or add a new account-protection scheme as part of strategy integration.

## Account and execution responsibility

The owner assigns account-level and trading-risk protections to Gemini. The local strategy evaluator must not be expanded with additional account protection rules. A local signal assessment is not execution authorization. Gemini and the visible MT5 action path must still verify the requested action from fresh screen evidence.

## Execution and platform boundary

- The Robot strategy is pure decision logic; it does not connect to cTrader or submit orders.
- MT5 remains the visible trading surface. No broker API, MQL5 EA or external order gateway.
- A signal is only a candidate. A tap or Accessibility callback is not proof of order placement.
- Missing, stale or ambiguous evidence must return WAIT.

## Validation

Unit tests verify deterministic calculations and rejection of invalid evidence. Further validation requires known candle fixtures, realistic spread/slippage assumptions where applicable, forward observation, and target-phone MT5 tests. Passing code tests does not prove profitability.
