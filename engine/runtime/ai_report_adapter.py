"""Convert a completed AI result into the dashboard report event payload.

This is a presentation adapter only. It does not invoke an AI model, authorize
an order, or infer missing market/account values.
"""
from __future__ import annotations

from datetime import datetime, timezone
from typing import Any

from engine.ai.decision_contract import AIResult


def to_dashboard_report(result: AIResult, *, analysed_at: datetime | None = None) -> dict[str, Any]:
    timestamp = analysed_at or datetime.now(timezone.utc)
    if timestamp.tzinfo is None:
        raise ValueError("analysed_at must include a timezone.")
    return {
        "decision": result.decision.value,
        "summary": result.rationale,
        "setupStrength": result.setup_strength,
        "entry": result.entry_price,
        "stopLoss": result.stop_loss,
        "takeProfit": result.take_profit,
        "suggestedLot": result.suggested_lot,
        "nextAction": (
            "Wait for the next eligible analysis and validated market update."
            if result.decision.value == "WAIT"
            else "Analysis proposal only; independent risk approval is required."
        ),
        "invalidation": result.invalidation,
        "analysedAt": timestamp.astimezone(timezone.utc).isoformat(),
        "source": "POVERTY KILLER AI decision engine",
        "status": "LATEST",
        "sourceCandleId": result.source_candle_id,
        "confidence": result.confidence,
        "inputTokens": result.input_tokens,
        "outputTokens": result.output_tokens,
        "executionAuthorized": False,
    }
