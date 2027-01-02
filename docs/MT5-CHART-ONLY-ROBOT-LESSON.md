# FULL MT5 ANDROID ROBOT LESSON

POVERTY KILLER — visible MetaTrader 5 operation

## Purpose

The Robot works across the visible MetaTrader 5 application when the task needs it. The chart remains the primary source for candle and indicator analysis, but the Robot is not restricted to the chart screen. It may navigate to Quotes, Chart, Trade/Positions, History or other relevant MT5 screens to inspect requested information or reach a required MT5 control. It must remain inside MT5 and must not treat another app as trading evidence.

This is a visual operating lesson, not a coordinate map. MT5 layouts, broker skins, screen sizes and enabled controls vary. Re-identify every screen and control from the current fresh observation. Never reuse stale coordinates or assume a control exists.

## Evidence and action rules

- Confirm MT5 is the foreground app and identify the current screen, visible symbol and timeframe when relevant.
- Use the chart for candle and indicator analysis. If the relevant evidence is covered, stale or ambiguous, WAIT.
- Navigate within MT5 when the task needs Quotes, Trade/Positions, History or another MT5 screen. Do not leave MT5 for evidence or execution.
- A one-click BUY/SELL button may submit immediately, so verify the intended side, visible symbol and configured volume before tapping. Preserve the visible symbol and configured volume exactly; do not silently substitute either value.
- Send one visible action per fresh frame. A gesture is not proof: Android accepting a gesture does not prove that MT5 completed the intended action; require a later fresh screen observation.
- After BUY or SELL, inspect the relevant MT5 position screen and require a later observation showing the matching position, symbol, side and volume.
- For an existing position, inspect its MT5 position details and use its visible Modify/SL/TP controls.
- BUY: SL below entry and TP above entry. SELL: SL above entry and TP below entry.
- Never invent SL/TP prices; use only owner-supplied or explicitly authorised values.
- Verify both saved values on a later fresh screen before reporting modification success.
- To close, identify the exact position in MT5, use its visible Close control, confirm the correct position if MT5 asks, and verify it is visibly closed on a later fresh screen.
- If a required screen or control cannot be identified, WAIT and report the exact limitation.

The owner selects the MT5 account. This workflow does not add an account-type gate. Account and risk protections are assigned to Gemini by the owner. Never use broker APIs, MQL5, external execution gateways or hidden order endpoints.
