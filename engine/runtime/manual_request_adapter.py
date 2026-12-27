"""Translate dashboard manual-order events into the existing safety validator.

Only trusted backend code may provide ManualBrokerContext. Browser-supplied
account, quote, margin, or broker metadata is deliberately not accepted here.
This adapter prepares an order plan; it never submits an order.
"""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
from math import isfinite
from typing import Any, Mapping

from engine.manual.manual_order_engine import (
    ManualBrokerContext, ManualOrderEngine, ManualOrderPlan, ManualOrderRequest, ManualSide,
)


@dataclass(frozen=True)
class ManualAdapterResult:
    accepted: bool
    reason: str
    plan: ManualOrderPlan | None = None


def _number(payload: Mapping[str, Any], key: str) -> float:
    value = payload.get(key)
    if isinstance(value, bool):
        raise ValueError(f"{key} must be numeric.")
    try:
        number = float(value)
    except (TypeError, ValueError):
        raise ValueError(f"{key} is missing or invalid.") from None
    if not isfinite(number):
        raise ValueError(f"{key} must be finite.")
    return number


class ManualRequestAdapter:
    """Strict adapter for pk:manual-order-request detail objects."""

    def __init__(self, engine: ManualOrderEngine | None = None) -> None:
        self._engine = engine or ManualOrderEngine()

    def prepare(
        self,
        detail: Mapping[str, Any],
        broker_context: ManualBrokerContext | None,
        *,
        received_at: datetime | None = None,
    ) -> ManualAdapterResult:
        if not isinstance(detail, Mapping):
            return ManualAdapterResult(False, "Manual order event must contain an object.")
        if broker_context is None:
            return ManualAdapterResult(False, "Trusted broker context is unavailable; no order was prepared.")
        request_id = detail.get("requestId") or detail.get("request_id")
        if not isinstance(request_id, str) or not request_id.strip() or len(request_id) > 128:
            return ManualAdapterResult(False, "A unique requestId is required for safe duplicate prevention.")
        side_text = str(detail.get("side", "")).upper()
        try:
            side = ManualSide(side_text)
        except ValueError:
            return ManualAdapterResult(False, "Order side must be BUY or SELL.")
        symbol = str(detail.get("symbol", "")).replace("/", "").upper()
        if symbol != "EURUSD":
            return ManualAdapterResult(False, "Only EUR/USD is enabled.")
        try:
            request = ManualOrderRequest(
                request_id=request_id.strip(),
                symbol=symbol,
                side=side,
                user_selected_lot=_number(detail, "lot"),
                stop_loss=_number(detail, "stopLoss"),
                take_profit=_number(detail, "takeProfit"),
                reference_price=_number(detail, "referencePrice"),
                created_at=received_at or datetime.now(timezone.utc),
            )
        except ValueError as exc:
            return ManualAdapterResult(False, str(exc))
        plan = self._engine.prepare(request, broker_context)
        return ManualAdapterResult(plan.accepted, plan.reason, plan)
