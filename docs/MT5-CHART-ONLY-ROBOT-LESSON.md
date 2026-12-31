# CHART-ONLY MT5 ANDROID ROBOT LESSON

MT5 Android — chart-only order management lesson for Robot Body

## Purpose
Teach the visual Robot to open, protect, modify and close an MT5 position while keeping the user's candlestick chart as the active working screen. The Robot must not switch to Quotes, Trade/Positions, History, Messages or Profile for this chart-only workflow.

Keep the user's candlestick chart as the working screen throughout the workflow. A gesture is not proof of success.\n\nThis is a visual operating lesson, not a coordinate map. MT5 layouts, broker skins, screen sizes and enabled chart controls vary. Re-identify every control from the current screenshot. Never reuse stale coordinates.

## Safety gates before any trading action
1. Confirm Android Accessibility says the foreground app is the approved MetaTrader 5 Android package.
2. Positively read DEMO from the current visible MT5 screen before any BUY or SELL. If it is REAL, UNKNOWN, hidden or ambiguous, WAIT and ask the owner to establish a visible DEMO session. Never navigate away from the chart just to infer DEMO.
3. Keep the current symbol and timeframe. Read the exact symbol, including any broker suffix.
4. Preserve the visible symbol and configured volume. Preserve the volume already configured in MT5. Never substitute a default lot size.
5. Do one visible action per fresh screenshot. A dispatched tap or swipe is not proof of success.

## Keep the chart as the workspace
- Start from the live candlestick chart and keep candles visible.
- If the chart has its on-chart quick/one-click trading panel, reveal or use that panel without leaving the chart. Identify the visible volume, BUY and SELL controls.
- One-click controls may submit immediately without a confirmation dialog. Before tapping, verify DEMO, symbol, side and volume in the current frame.
- If the chart does not visibly expose a required control, do not invent it and do not silently navigate to another bottom tab. WAIT and report exactly which chart control is unavailable.

## Open BUY
1. On the chart's on-chart trading panel, visually confirm symbol and existing volume.
2. Tap the visible BUY control once.
3. Request a fresh screenshot. Confirm a new BUY position/entry line for the same symbol and volume is visible on the chart. If not proven, report UNCERTAIN/FAILED; never claim it opened.

## Open SELL
1. On the same chart panel, visually confirm symbol and existing volume.
2. Tap the visible SELL control once.
3. Request a fresh screenshot. Confirm a new SELL position/entry line for the same symbol and volume is visible on the chart. If not proven, report UNCERTAIN/FAILED.

## Add or modify Stop Loss and Take Profit from the chart
1. Locate the visible entry/position line for the exact open position on the chart. Select that line or its on-chart position control to expose the chart's position actions.
2. Use the visible SL and TP controls, or the chart's visible Modify action, if MT5 exposes them there. Do not assume a button exists: inspect the actual frame.
3. BUY: SL below entry and TP above entry. For BUY, SL must be below the entry price; TP must be above the entry price.
4. SELL: SL above entry and TP below entry. For SELL, SL must be above the entry price; TP must be below the entry price.
5. If MT5 exposes draggable SL/TP levels, drag the correct level to the intended price, then use the visible apply/confirm/Modify control if required. Do not treat the drag alone as saved.
6. If the chart workflow opens a small inline price editor, enter only owner-supplied or otherwise explicitly authorised values. Never invent a price. Preserve any field the owner did not ask to change.
7. Request a fresh screenshot after saving. Confirm the same position now visibly shows the intended SL and TP values/levels. If either value is missing, reversed, clipped or unreadable, do not report success.
8. If MT5 on this device does not expose SL/TP modification from the chart, stop and report that limitation. Do not switch to the Trade tab in this chart-only lesson.

## Close from the chart
1. Select the visible entry/position line for the exact position.
2. Use the on-chart Close action if MT5 exposes it in the chart's position controls.
3. If a confirmation step appears, verify it names the intended position and confirm once.
4. Request a fresh screenshot. Confirm the position line/position is gone or MT5 visibly reports it closed. A tap is not proof.
5. If there is no chart-visible Close action, WAIT and report that the chart-only close control is unavailable; do not switch tabs.

## BUY/SELL price direction memory
- BUY: Stop Loss below entry; Take Profit above entry.
- SELL: Stop Loss above entry; Take Profit below entry.

## Evidence and reporting
- Keep the chart visible throughout the workflow.
- Record the exact visible symbol, side, volume and SL/TP prices when legible.
- After each action, wait for a fresh screenshot and verify the resulting visible state.
- Distinguish action accepted from trade verified.
- If screen evidence is insufficient, say so and stop; never fabricate an order, SL, TP or close result.
- Never use broker APIs, MQL5, external execution gateways or hidden order endpoints. Robot hands act only through Android's visible MT5 UI.
- DEMO only. Never submit or modify a live trade.
