# POVERTY KILLER Robot Strategy V1.0

Status: trading strategy implementation baseline. The Robot does not restrict operation by DEMO/REAL account type. It is not a profit guarantee.

## Instrument and data cadence
- Analyse the instrument currently selected on the visible MT5 chart; support FX pairs, metals and other instruments when their broker contract metadata is available.
- H1 is the primary directional timeframe; H4 confirms or may be neutral, but a clearly opposing H4 trend blocks the trade.
- M15 is the entry timeframe.
- Use five completed H1 candles as the initial structure lookback when building support/resistance.
- Evaluate a setup only once per newly completed M15 candle. Use the shared cTrader stream/cache and locally calculated indicators. Do not poll/download duplicate candles per engine.

## Indicators
- EMA 50 and EMA 200 on H1/H4.
- RSI 14 and ATR 14.
- H1 support/resistance.
- M15 candle confirmation: engulfing, pin bar, or strong directional close with clear rejection.
- RSI BUY range 40-70 (preferred 45-65); SELL range 30-60 (preferred 35-55). RSI is supporting evidence, never a standalone trigger.

## Entry sequence
1. Fresh market snapshot for the currently selected MT5 instrument.
2. Approved EAT session and no major-news blackout.
3. H1 trend and EMA alignment; H4 aligned or neutral, never strongly opposing.
4. Meaningful H1 resistance break for BUY or support break for SELL.
5. Break distance must exceed the adaptive floor: max(2 pips, 1.5 x spread, 0.15 x ATR14 in pips).
6. Wait for at least one completed M15 retest/confirmation candle. A strong completed candle is enough; do not require two by default.
7. BUY requires bullish M15 confirmation and RSI 40-70. SELL requires bearish confirmation and RSI 30-60.
8. Reject chasing: distance from EMA50 must not exceed the smaller of 60 pips or 1.5 x ATR14, with a 12-pip minimum allowance.
9. Reject entry if there is not enough room for at least 2R before the next important H1 structure.

## Stop loss and targets
- Stop must be beyond the retest swing extreme.
- Initial stop distance: 12-18 pips. If the correct structural stop does not fit, skip; never place an artificially tight stop.
- Close 50% at 2R.
- Target the remainder at 4R or an earlier significant H1 structure, whichever comes first.

## User-selected lot
- The user chooses the lot in the dashboard. The engine must pass that exact lot through and must never silently resize it.
- Validate against broker minimum, maximum and volume step.
- Estimate loss at the proposed stop using broker-provided pip value per lot.
- Reject the order candidate if the chosen lot would risk more than 1% of account equity. The user can choose a smaller lot and try again.
- The trusted execution service must repeat the broker lot and risk checks before sending an order.

## Risk controls
- Risk ceiling: 1% equity per trade.
- Maximum 3 entries per day and 2 losing trades per day.
- Stop new entries at -3% daily equity change or +4% daily profit protection.
- Maximum one open position initially.
- No martingale, no loss recovery doubling, no automatic lot increase.
- Maximum 30-minute blackout around high-impact news.
- The owner selects the MT5 account; the Robot does not inspect or gate trading by account type.

## Data and execution safety
- Robot strategy is pure decision logic; it does not connect to cTrader or submit orders.
- AI, Robot and Manual modes share one market-data gateway, cached candles, locally calculated indicators and one server-side risk/execution service.
- Deduplicate by symbol, strategy mode and completed M15 candle identifier.
- A signal is only a candidate. Revalidate account identity, permissions, current quote, spread, SL/TP, volume, daily limits and idempotency at execution time.
- Broker confirmation, not a button click or signal, determines whether an order was actually placed.

## Trading validation plan
- Unit tests for BUY, SELL, WAIT and all risk blocks.
- Historical/backtest validation with realistic spread, commission, slippage and rejected orders.
- Separate results for trending, ranging and high-volatility conditions.
- Forward test on the owner's selected MT5 account and review of drawdown, average R, profit factor, missed entries, late entries and duplicate prevention.
- Do not optimize settings on a tiny sample or use backtest performance as a guarantee of future results.
