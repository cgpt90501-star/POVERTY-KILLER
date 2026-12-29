"""Deterministic safety gate for Groq's autonomous EUR/USD proposals.

Groq remains the only component that chooses BUY, SELL or WAIT. This module
does not generate signals or change a directional decision; it only rejects
proposals that violate account, freshness, DEMO, volume or loss limits.
It never communicates with a broker or submits an order.
"""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
from math import isfinite


@dataclass(frozen=True)
class AIDecision:
    decision: str
    symbol: str
    confidence: float
    observed_at: datetime
    entry_price: float | None = None
    stop_loss: float | None = None
    take_profit: float | None = None


@dataclass(frozen=True)
class AccountRiskContext:
    demo_account_verified: bool
    equity: float
    selected_lot: float
    broker_min_lot: float
    broker_max_lot: float
    broker_lot_step: float
    pip_value_per_lot: float
    daily_losses: int
    daily_entries: int
    daily_equity_change_percent: float
    open_positions: int
    observed_at: datetime


@dataclass(frozen=True)
class RiskGateResult:
    decision: str
    accepted: bool
    execution_authorized: bool
    reason: str
    estimated_risk_percent: float | None = None
    entry_price: float | None = None
    stop_loss: float | None = None
    take_profit: float | None = None


@dataclass(frozen=True)
class RiskLimits:
    max_risk_percent: float = 1.0
    max_daily_losses: int = 2
    max_daily_entries: int = 3
    daily_loss_stop_percent: float = 3.0
    daily_profit_protection_percent: float = 4.0
    max_open_positions: int = 1
    max_decision_age_seconds: int = 120
    max_account_context_age_seconds: int = 30
    pip_size: float = 0.0001


def _finite_positive(value: object) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool) and isfinite(float(value)) and float(value) > 0


def _reject(reason: str) -> RiskGateResult:
    return RiskGateResult("WAIT", False, False, reason)


class AIDecisionRiskGate:
    """Validate AI proposals without becoming a second trading strategy."""

    def __init__(self, limits: RiskLimits = RiskLimits()) -> None:
        if limits.max_risk_percent <= 0 or limits.pip_size <= 0:
            raise ValueError("Risk percentage and pip size must be positive.")
        if limits.max_decision_age_seconds < 1 or limits.max_account_context_age_seconds < 1:
            raise ValueError("Freshness limits must be positive.")
        self.limits = limits

    def validate(
        self,
        proposal: AIDecision,
        account: AccountRiskContext,
        *,
        now: datetime | None = None,
    ) -> RiskGateResult:
        decision = str(proposal.decision).upper()
        if decision == "WAIT":
            return RiskGateResult("WAIT", True, False, "Groq selected WAIT; no order is permitted.")
        if decision not in {"BUY", "SELL"}:
            return _reject("AI decision is not BUY, SELL or WAIT.")
        if proposal.symbol.strip().upper().replace("/", "").removesuffix("M") != "EURUSD":
            return _reject("Only EUR/USD is permitted.")
        if not isinstance(proposal.observed_at, datetime) or proposal.observed_at.tzinfo is None:
            return _reject("AI decision timestamp must include a timezone.")
        if not isinstance(account.observed_at, datetime) or account.observed_at.tzinfo is None:
            return _reject("Account risk context timestamp must include a timezone.")

        current = now or datetime.now(timezone.utc)
        if current.tzinfo is None:
            return _reject("Validation time must include a timezone.")
        decision_age = (current - proposal.observed_at).total_seconds()
        account_age = (current - account.observed_at).total_seconds()
        if decision_age < -2 or decision_age > self.limits.max_decision_age_seconds:
            return _reject("AI decision is stale or timestamp-invalid.")
        if account_age < -2 or account_age > self.limits.max_account_context_age_seconds:
            return _reject("Account and broker risk context is stale or timestamp-invalid.")

        try:
            confidence = float(proposal.confidence)
        except (TypeError, ValueError):
            return _reject("AI confidence is missing or invalid.")
        if not isfinite(confidence) or not 0 <= confidence <= 1:
            return _reject("AI confidence must be between 0 and 1.")
        if not account.demo_account_verified:
            return _reject("Verified DEMO account identity is required.")
        if account.daily_losses >= self.limits.max_daily_losses:
            return _reject("Daily loss limit reached.")
        if account.daily_entries >= self.limits.max_daily_entries:
            return _reject("Daily trade limit reached.")
        if not isinstance(account.daily_equity_change_percent, (int, float)) or not isfinite(float(account.daily_equity_change_percent)):
            return _reject("Daily equity result is missing or invalid.")
        if account.daily_equity_change_percent <= -self.limits.daily_loss_stop_percent:
            return _reject("Daily equity-loss protection reached.")
        if account.daily_equity_change_percent >= self.limits.daily_profit_protection_percent:
            return _reject("Daily profit-protection target reached.")
        if account.open_positions >= self.limits.max_open_positions:
            return _reject("Maximum open-position limit reached.")

        for name, value in (
            ("entry", proposal.entry_price),
            ("stop-loss", proposal.stop_loss),
            ("take-profit", proposal.take_profit),
            ("equity", account.equity),
            ("selected lot", account.selected_lot),
            ("broker minimum lot", account.broker_min_lot),
            ("broker maximum lot", account.broker_max_lot),
            ("broker lot step", account.broker_lot_step),
            ("pip value", account.pip_value_per_lot),
        ):
            if not _finite_positive(value):
                return _reject(f"Valid positive {name} is required.")

        entry = float(proposal.entry_price)
        stop = float(proposal.stop_loss)
        target = float(proposal.take_profit)
        if decision == "BUY" and not stop < entry < target:
            return _reject("BUY prices must satisfy Stop Loss < Entry < Take Profit.")
        if decision == "SELL" and not target < entry < stop:
            return _reject("SELL prices must satisfy Take Profit < Entry < Stop Loss.")

        if account.broker_max_lot < account.broker_min_lot:
            return _reject("Broker lot bounds are invalid.")
        if not account.broker_min_lot <= account.selected_lot <= account.broker_max_lot:
            return _reject("Selected lot is outside broker volume limits.")
        step_units = (account.selected_lot - account.broker_min_lot) / account.broker_lot_step
        if abs(step_units - round(step_units)) > 1e-6:
            return _reject("Selected lot does not match the broker volume step.")

        stop_pips = abs(entry - stop) / self.limits.pip_size
        estimated_risk = (
            account.selected_lot * account.pip_value_per_lot * stop_pips
            / account.equity * 100.0
        )
        if not isfinite(estimated_risk) or estimated_risk > self.limits.max_risk_percent + 1e-9:
            return _reject(
                f"Proposed Stop Loss risks {estimated_risk:.2f}% of equity; "
                f"the permitted maximum is {self.limits.max_risk_percent:.2f}%."
            )

        # Accepted means risk checks passed, not that broker execution happened.
        return RiskGateResult(
            decision=decision,
            accepted=True,
            execution_authorized=True,
            reason="AI proposal passed DEMO and deterministic risk checks; broker preflight and execution confirmation are still required.",
            estimated_risk_percent=estimated_risk,
            entry_price=entry,
            stop_loss=stop,
            take_profit=target,
        )
