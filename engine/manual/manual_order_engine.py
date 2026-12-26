"""POVERTY KILLER manual-order preparation and safety gate.

The user explicitly chooses BUY/SELL and the lot in the dashboard. This module
validates that intent against a fresh quote, verified DEMO account, broker
volume rules, structural SL/TP direction, and the 1% risk ceiling. It does not
connect to cTrader or submit an order. A trusted executor must revalidate and
submit once, then return the broker's actual confirmation.
"""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
from enum import Enum
import hashlib
import json
from math import isfinite


class ManualSide(str, Enum):
    BUY = "BUY"
    SELL = "SELL"


@dataclass(frozen=True)
class ManualOrderRequest:
    request_id: str
    symbol: str
    side: ManualSide
    user_selected_lot: float
    stop_loss: float
    take_profit: float
    reference_price: float
    created_at: datetime


@dataclass(frozen=True)
class ManualBrokerContext:
    environment: str
    account_verified: bool
    trading_permission: bool
    quote_bid: float
    quote_ask: float
    quote_observed_at: datetime
    quote_max_age_seconds: int
    digits: int
    pip_size: float
    broker_min_lot: float
    broker_max_lot: float
    broker_lot_step: float
    pip_value_per_lot_account_currency: float
    equity_account_currency: float
    margin_available_account_currency: float
    estimated_margin_required_account_currency: float
    daily_entries: int = 0
    daily_losses: int = 0
    daily_equity_change_percent: float = 0.0
    open_positions: int = 0


@dataclass(frozen=True)
class ManualOrderPlan:
    accepted: bool
    reason: str
    request_id: str
    symbol: str
    side: ManualSide
    volume_lots: float
    entry_reference: float
    stop_loss: float
    take_profit: float
    stop_distance_pips: float
    take_profit_distance_pips: float
    estimated_stop_risk_percent: float
    idempotency_key: str


def _finite(value: float) -> bool:
    try:
        return isfinite(float(value))
    except (TypeError, ValueError):
        return False


def _rejected(req: ManualOrderRequest, reason: str) -> ManualOrderPlan:
    return ManualOrderPlan(
        False, reason, req.request_id, req.symbol, req.side, 0.0,
        req.reference_price, req.stop_loss, req.take_profit, 0.0, 0.0,
        0.0, "",
    )


class ManualOrderEngine:
    """Deterministic validator. No broker/network side effects."""

    def __init__(
        self,
        *,
        symbol: str = "EURUSD",
        max_risk_percent: float = 1.0,
        max_daily_entries: int = 3,
        max_daily_losses: int = 2,
        daily_loss_stop_percent: float = 3.0,
        daily_profit_protection_percent: float = 4.0,
        max_open_positions: int = 1,
        max_quote_age_seconds: int = 10,
    ) -> None:
        self.symbol = symbol
        self.max_risk_percent = max_risk_percent
        self.max_daily_entries = max_daily_entries
        self.max_daily_losses = max_daily_losses
        self.daily_loss_stop_percent = daily_loss_stop_percent
        self.daily_profit_protection_percent = daily_profit_protection_percent
        self.max_open_positions = max_open_positions
        self.max_quote_age_seconds = max_quote_age_seconds

    def prepare(
        self, request: ManualOrderRequest, broker: ManualBrokerContext
    ) -> ManualOrderPlan:
        if not request.request_id or len(request.request_id) > 128:
            return _rejected(request, "A unique manual request ID is required.")
        if request.symbol != self.symbol:
            return _rejected(request, "Only EUR/USD is enabled.")
        if not isinstance(request.side, ManualSide):
            return _rejected(request, "Order side must be BUY or SELL.")
        if request.created_at.tzinfo is None or broker.quote_observed_at.tzinfo is None:
            return _rejected(request, "Request and quote timestamps must include a timezone.")
        if broker.environment != "DEMO" or not broker.account_verified:
            return _rejected(request, "A verified DEMO account is required; LIVE is disabled.")
        if not broker.trading_permission:
            return _rejected(request, "The connected cTrader account has no verified trading permission.")

        now = datetime.now(timezone.utc)
        quote_time = broker.quote_observed_at.astimezone(timezone.utc)
        age = (now - quote_time).total_seconds()
        if age < -2 or age > min(self.max_quote_age_seconds, broker.quote_max_age_seconds):
            return _rejected(request, "The broker quote is stale or has an invalid timestamp.")

        numeric = (
            request.user_selected_lot, request.stop_loss, request.take_profit,
            request.reference_price, broker.quote_bid, broker.quote_ask,
            broker.pip_size, broker.broker_min_lot, broker.broker_max_lot,
            broker.broker_lot_step, broker.pip_value_per_lot_account_currency,
            broker.equity_account_currency, broker.margin_available_account_currency,
            broker.estimated_margin_required_account_currency,
            broker.daily_equity_change_percent,
        )
        if not all(_finite(x) for x in numeric):
            return _rejected(request, "Required price, lot, account or broker data is missing.")
        if (
            broker.quote_bid <= 0 or broker.quote_ask < broker.quote_bid
            or broker.pip_size <= 0 or broker.digits < 0 or broker.digits > 8
            or broker.equity_account_currency <= 0
            or broker.pip_value_per_lot_account_currency <= 0
            or broker.broker_min_lot <= 0
            or broker.broker_max_lot < broker.broker_min_lot
            or broker.broker_lot_step <= 0
        ):
            return _rejected(request, "Broker quote, pip value, equity or lot metadata is invalid.")
        if not (broker.broker_min_lot <= request.user_selected_lot <= broker.broker_max_lot):
            return _rejected(request, "Your selected lot is outside the broker's allowed range.")
        units = (request.user_selected_lot - broker.broker_min_lot) / broker.broker_lot_step
        if abs(units - round(units)) > 1e-6:
            return _rejected(request, "Your selected lot does not match the broker's volume step.")
        if broker.daily_entries >= self.max_daily_entries or broker.daily_losses >= self.max_daily_losses:
            return _rejected(request, "The daily trade or loss limit has been reached.")
        if broker.daily_equity_change_percent <= -self.daily_loss_stop_percent:
            return _rejected(request, "Daily loss protection has stopped trading.")
        if broker.daily_equity_change_percent >= self.daily_profit_protection_percent:
            return _rejected(request, "Daily profit protection has stopped new entries.")
        if broker.open_positions >= self.max_open_positions:
            return _rejected(request, "The maximum open-position limit has been reached.")
        if broker.estimated_margin_required_account_currency <= 0 or (
            broker.estimated_margin_required_account_currency > broker.margin_available_account_currency
        ):
            return _rejected(request, "Insufficient available margin for this order.")

        entry = broker.quote_ask if request.side is ManualSide.BUY else broker.quote_bid
        # Do not silently replace the user's price. Reject if the quote moved too far.
        tolerance = max(broker.pip_size * 2.0, broker.pip_size)
        if abs(request.reference_price - entry) > tolerance:
            return _rejected(request, "Price moved more than the allowed 2-pip confirmation window. Review and submit again.")
        if request.side is ManualSide.BUY:
            if not (request.stop_loss < entry < request.take_profit):
                return _rejected(request, "For BUY: Stop Loss must be below entry and Take Profit above entry.")
        else:
            if not (request.take_profit < entry < request.stop_loss):
                return _rejected(request, "For SELL: Take Profit must be below entry and Stop Loss above entry.")

        sl_pips = abs(entry - request.stop_loss) / broker.pip_size
        tp_pips = abs(request.take_profit - entry) / broker.pip_size
        if sl_pips <= 0 or tp_pips <= 0:
            return _rejected(request, "Stop Loss and Take Profit distances must be positive.")
        risk_amount = (
            request.user_selected_lot
            * broker.pip_value_per_lot_account_currency
            * sl_pips
        )
        risk_percent = risk_amount / broker.equity_account_currency * 100.0
        if risk_percent > self.max_risk_percent + 1e-9:
            return _rejected(
                request,
                f"Selected lot risks about {risk_percent:.2f}% at this Stop Loss; "
                f"the maximum is {self.max_risk_percent:.2f}%. Reduce the lot or adjust the stop.",
            )

        identity = {
            "request_id": request.request_id,
            "symbol": request.symbol,
            "side": request.side.value,
            "lot": request.user_selected_lot,
            "sl": request.stop_loss,
            "tp": request.take_profit,
            "account_environment": broker.environment,
        }
        key = hashlib.sha256(
            json.dumps(identity, sort_keys=True, separators=(",", ":")).encode()
        ).hexdigest()
        return ManualOrderPlan(
            True, "Validated manual DEMO order intent; broker submission is still required.",
            request.request_id, request.symbol, request.side,
            request.user_selected_lot, entry, request.stop_loss, request.take_profit,
            sl_pips, tp_pips, risk_percent, key,
        )
