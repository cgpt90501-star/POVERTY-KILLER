# POVERTY KILLER — Optional Robot Trading Modes

## Scope and independence

Scalping and Professional are optional Robot-only strategy profiles. They do not depend on Gemini and must never start, stop, pause, or reconfigure the main Robot session, screen capture, Accessibility hands, or AI runtime.

- Both OFF: preserve existing Robot behaviour exactly.
- Scalping ON: select the short-horizon Robot strategy profile.
- Professional ON: select the multi-timeframe professional profile.
- Both ON: evaluate both profiles independently, deduplicate by symbol/mode/completed candle, and never send duplicate orders. If directions conflict, return WAIT.
- Changing a switch changes only the saved preference. It is not a Start/Stop command.

## Scalping strategy profile

Use M1, M5 and M15. M5 supplies the immediate trend/structure; M15 supplies context; M1 supplies the entry trigger. The profile is symbol-agnostic, but symbol metadata must be positively read from the selected MT5 chart. It must use each instrument's verified tick size, tick value, digits, contract size, spread and volume step. FX pip assumptions must never be reused for XAUUSD or other metals.

1. Establish M5 direction using EMA 20/50 slope and price location. Prefer M15 EMA 50/200 alignment; block a clear higher-timeframe contradiction.
2. Wait for price to pull back toward the M5 EMA 20/50 area or a recently confirmed intraday structure level. Do not chase extended candles.
3. Use M1 only after a completed pullback/rejection or engulfing candle in the M5 direction.
4. RSI 14 is confirmation: BUY momentum should recover/hold above 50; SELL momentum should fall/hold below 50. RSI 70/30 is context, not an automatic reversal instruction.
5. Require fresh, uniquely identified bid/ask and acceptable spread. Reject spread spikes, low-liquidity periods, ambiguous quotes, flat/choppy EMA structure, and conflicting evidence.
6. Place a structural stop beyond the confirmed micro swing. Calculate position risk from verified instrument contract metadata and the existing MT5-configured volume. If the stop, volume or risk cannot be validated, WAIT.
7. Do not inspect or restrict trading based on account type; at most 1% equity risk, 3 entries/day, 2 losses/day, daily stop at -3% and protection at +4%. No martingale, grid, averaging down or loss-recovery sizing.
8. Never assume a trade succeeded from a tap. Re-read a fresh MT5 screen and verify symbol, side, volume, SL/TP and visible position before any next action.

## Professional strategy profile

Use H4 for broad context, H1 for trend and structure, and M15 for entry. Preserve the existing EMA 50/200, RSI 14, five-completed-candle H1 support/resistance, breakout/retest and candle-confirmation rules. Trade only the configured London and New York EAT sessions, respect high-impact news blackout, avoid chasing, require at least 2R space to nearby structure, and preserve the owner's risk and exit limits.

## Combined mode

Each profile returns BUY, SELL or WAIT with its evidence and reason. If both return the same direction, the shared execution controller may consider one order only after all common safety gates. If either returns WAIT, the combined decision is WAIT. Both modes must independently agree on the same direction. If directions conflict, the combined decision is WAIT. Never double the risk or create one order per profile.

## Current implementation boundary

The app now stores the two independent mode switches and exposes the strategy specifications. The current Body does not yet have a verified local OHLC/indicator feed for M1/M5/M15 across all symbols or an autonomous non-Gemini strategy-to-chart-order execution controller. Therefore selecting a mode is not proof that it can currently place trades. Until those missing components are implemented and tested, it must not invent chart values or place orders. The existing EUR/USD evaluator remains unchanged when both optional modes are OFF.
