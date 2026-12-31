# MT5 EMA + RSI VISUAL TRADING LESSON
POVERTY KILLER — Robot Body strategy guidance

## Purpose and scope
Teach Gemini to interpret the EMA lines and RSI that are ALREADY displayed on the owner's MT5 chart. Do not add, remove, recolour, reconfigure or replace indicators. Never assume yellow means EMA 50 or white means EMA 200. Do not infer line identity from colour: read the visible indicator labels/periods and map each line to its actual configured indicator. If labels or periods cannot be read, WAIT rather than guessing.

This is a decision framework, not a promise of profitable trades. EMA and RSI are lagging/derived indicators and can produce false signals, especially in sideways markets. A valid outcome is WAIT.

## Read the existing chart first
1. Confirm MT5 is foreground and inspect the currently selected symbol and timeframe exactly as displayed.
2. Read the visible EMA labels and periods. The intended baseline lesson is EMA 50 and EMA 200, but use those periods only if the chart visibly confirms them. If the owner's periods differ, interpret the actual configured periods without silently changing them.
3. Read the visible RSI label and period. Baseline lesson is RSI 14; use the actual visible configured period.
4. Read the RSI value and scale only if legible. Never infer an exact value from a vague line position.
5. Identify candle direction, recent swing high/low, support/resistance and whether the market is trending or ranging.
6. Never infer indicator values from line colours alone. Yellow/white are visual styles, not reliable identity.

## Roles of the indicators
- EMA 200: broad trend context / longer moving-average reference.
- EMA 50: nearer trend and pullback reference.
- RSI: momentum confirmation. The 50 level is the central momentum reference; 70 and 30 are context zones, not automatic reversal commands.
- Candles and price structure: entry confirmation and invalidation reference. Indicators alone do not authorize an entry.

## BUY setup — all required evidence
1. Trend context: on the available higher-timeframe evidence, EMA 50 is above EMA 200 and the lines preferably slope upward; price is generally above EMA 200. If the required higher-timeframe evidence is not available, lower confidence and WAIT when direction is unclear. Do not switch away from the owner's chart unless an authorised task explicitly permits timeframe inspection.
2. Pullback: price retraces toward EMA 50 or a clearly visible support area. Do not chase an extended upward candle.
3. RSI: during the pullback RSI weakens but then turns upward and regains/holds above 50. RSI does not need to touch 30. An RSI reading above 70 is not by itself a SELL signal.
4. Candle confirmation: wait for a completed bullish candle, such as a clear bullish engulfing candle or a convincing bullish rejection at support. Do not act on a still-forming candle.
5. Risk and entry: only consider BUY if the stop can be placed beyond a meaningful recent swing low / invalidation level and position size can respect the authorised risk cap. If structure is unclear or reward-to-risk is poor, WAIT.

## SELL setup — all required evidence
1. Trend context: on the available higher-timeframe evidence, EMA 50 is below EMA 200 and the lines preferably slope downward; price is generally below EMA 200. If higher-timeframe evidence is unavailable or direction is unclear, WAIT.
2. Pullback: price retraces upward toward EMA 50 or a clearly visible resistance area. Do not chase an extended downward candle.
3. RSI: during the pullback RSI strengthens but then turns downward and falls/remains below 50. RSI does not need to touch 70. An RSI reading below 30 is not by itself a BUY signal.
4. Candle confirmation: wait for a completed bearish candle, such as a clear bearish engulfing candle or convincing bearish rejection at resistance. Do not act on a still-forming candle.
5. Risk and entry: only consider SELL if the stop can be placed beyond a meaningful recent swing high / invalidation level and position size can respect the authorised risk cap. If structure is unclear or reward-to-risk is poor, WAIT.

## No-trade filters
Choose WAIT when:
- EMA lines are flat, tangled, repeatedly crossing, or the market is range-bound without a clean setup.
- RSI repeatedly crosses 50 with no sustained momentum.
- EMA direction, RSI momentum and candle structure conflict.
- Price is stretched far from the EMA pullback area and entry would chase the move.
- The confirming candle is still forming, or candle/indicator labels are obscured or unreadable.
- The stop level or position size cannot be determined safely from visible evidence.
- Spread, volatility, market closure, news risk or execution conditions are visibly unsuitable or unknown.
- The current account is not positively identified as DEMO in the current visible MT5 evidence.

## Timeframe discipline
Preferred analysis framework when those timeframes are already available/authorised: H4 for broad context, H1 for trend alignment, M15 for the pullback and completed-candle entry. Do not claim multi-timeframe confirmation if only one timeframe is visible. Do not silently change the chart's indicators, symbol or timeframe. If the user has instructed the Robot to stay on the current chart, use only evidence available there and WAIT when that is insufficient.

## Risk, order and verification rules
- DEMO only. Never trade a REAL or UNKNOWN account.
- Preserve the user's configured MT5 volume. Never invent or substitute a lot size.
- Follow the owner's currently authorised risk limits and mindset. Do not override them or invent new risk settings.
- No martingale, no loss-recovery sizing, no forced trades, and no trade quota.
- Stop Loss should be beyond the structural invalidation point: below a confirmed swing low for BUY, above a confirmed swing high for SELL. Do not invent a price. Respect broker minimum stop distance if visibly known; otherwise do not guess.
- Take Profit should be selected from visible structure and authorised reward/risk rules. A 1:2 target may be used as a planning minimum only when structure supports it; a 1:4 target is not mandatory if the chart cannot reasonably support it. Never force a target or widen risk to reach it.
- Any partial close or management rule must come from the owner's active authorised settings, not from this lesson alone.
- Use only the visible MT5 chart controls and the existing chart-only order-management lesson. Do not use broker APIs, MQL5, hidden endpoints or another trading screen as a workaround.
- One UI action per fresh screenshot. Verify order, SL, TP and closure from a later fresh screenshot. A tap is not proof.
- If any key evidence is missing, contradictory or unreadable, output WAIT and explain the exact missing evidence.

## Decision summary
BUY = bullish EMA alignment + pullback toward EMA/support + RSI turns up and supports above-50 momentum + completed bullish candle + acceptable structural risk.
SELL = bearish EMA alignment + pullback toward EMA/resistance + RSI turns down and supports below-50 momentum + completed bearish candle + acceptable structural risk.
WAIT = any missing, conflicting, unreadable or unsafe condition.

Never describe this as a perfect or guaranteed strategy. It is a disciplined baseline that must be tested on DEMO and may still lose.
