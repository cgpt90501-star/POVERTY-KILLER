# CHART-ONLY MT5 ANDROID ROBOT LESSON

POVERTY KILLER — visible MT5 chart operation

## Purpose

Keep the user's candlestick chart as the working screen while the Robot observes and acts through Android's visible UI. Do not navigate to Quotes, Trade/Positions, History, Messages or Profile for this workflow.

This is a visual operating lesson, not a coordinate map. MT5 layouts, broker skins, screen sizes and enabled chart controls vary. Re-identify every control from the current fresh screen. Never reuse stale coordinates.

## Evidence and action rules

- Confirm MT5 is the foreground app and verify the visible symbol/timeframe.
- Keep candles visible. If the chart is covered, stale, or ambiguous, WAIT.
- Use only controls visibly exposed on the chart: its quick/one-click BUY/SELL panel, chart position line, inline SL/TP or Modify controls, draggable SL/TP levels and on-chart Close control.
- A one-click button may submit immediately, so verify the intended side and visible configured volume before tapping. Before BUY/SELL, preserve the visible symbol and configured volume exactly; do not silently substitute either value.
- Send one visible action per fresh frame. A gesture is not proof: Android accepting a gesture does not prove that MT5 completed the intended action; require a later fresh screen observation.
- After BUY or SELL, require a later screen observation showing the matching position, symbol, side and volume.
- For a position visible on the chart, select its entry/position line or on-chart control. Use visible SL/TP or Modify controls.
- BUY: SL below entry and TP above entry. SELL: SL above entry and TP below entry.
- Never invent SL/TP prices; use only owner-supplied or explicitly authorised values.
- Verify both saved values on a later fresh screen before reporting modification success.
- To close, use the visible on-chart Close control for the exact position and verify it is visibly closed on a later fresh screen.
- If a required control is not exposed on the chart, WAIT and report the exact limitation. Do not switch tabs as a workaround.

The owner selects the MT5 account. This workflow does not add an account-type gate. Account and risk protections are assigned to Gemini by the owner. Never use broker APIs, MQL5, external execution gateways or hidden order endpoints.
