"""POVERTY KILLER AI decision adapter.

This module is deliberately provider-neutral. It prepares one compact analysis
request per eligible, completed M15 setup; it does not poll cTrader, fetch
candles, hold credentials, or submit orders.

The connected model must return a strict JSON decision. Its output is advisory:
the shared server-side risk gate and order executor remain the only components
allowed to authorize and submit an order.
"""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
from enum import Enum
import hashlib
import json
from typing import Any, Callable, Mapping


class AIDecision(str, Enum):
    BUY = "BUY"
    SELL = "SELL"
    WAIT = "WAIT"


@dataclass(frozen=True)
class MarketContext:
    """Compact snapshot produced from the shared cached/streaming data gateway."""
    symbol: str
    completed_m15_candle_id: str
    observed_at: datetime
    bid: float
    ask: float
    spread_pips: float
    m15_summary: Mapping[str, Any]
    h1_summary: Mapping[str, Any]
    h4_summary: Mapping[str, Any]
    indicators: Mapping[str, Any]
    session_allowed: bool
    high_impact_news_clear: bool
    data_fresh: bool
    demo_account_verified: bool

    def validate(self) -> None:
        if self.symbol != "EURUSD":
            raise ValueError("AI analysis is restricted to EURUSD.")
        if not self.completed_m15_candle_id:
            raise ValueError("A completed M15 candle identifier is required.")
        if self.observed_at.tzinfo is None:
            raise ValueError("observed_at must be timezone-aware.")
        if not all(_finite_positive(x) for x in (self.bid, self.ask)):
            raise ValueError("A valid positive bid and ask are required.")
        if self.bid > self.ask:
            raise ValueError("Bid cannot exceed ask.")
        if not _finite_nonnegative(self.spread_pips):
            raise ValueError("Spread must be a non-negative pip value.")
        if not self.data_fresh:
            raise ValueError("Stale market context cannot be analysed.")
        if not self.demo_account_verified:
            raise ValueError("DEMO account identity must be verified.")

    def compact_payload(self) -> dict[str, Any]:
        self.validate()
        return {
            "symbol": self.symbol,
            "candle_id": self.completed_m15_candle_id,
            "observed_at": self.observed_at.astimezone(timezone.utc).isoformat(),
            "bid": self.bid,
            "ask": self.ask,
            "spread_pips": self.spread_pips,
            "m15": dict(self.m15_summary),
            "h1": dict(self.h1_summary),
            "h4": dict(self.h4_summary),
            "indicators": dict(self.indicators),
            "session_allowed": self.session_allowed,
            "high_impact_news_clear": self.high_impact_news_clear,
        }


@dataclass(frozen=True)
class AIResult:
    decision: AIDecision
    confidence: float
    rationale: str
    invalidation: str
    source_candle_id: str


def _finite_positive(value: Any) -> bool:
    try:
        number = float(value)
        return number > 0 and number < float("inf")
    except (TypeError, ValueError):
        return False


def _finite_nonnegative(value: Any) -> bool:
    try:
        number = float(value)
        return number >= 0 and number < float("inf")
    except (TypeError, ValueError):
        return False


class AITradingEngine:
    """Rate-limited orchestration shell; inject a model callable at deployment."""

    def __init__(
        self,
        model_call: Callable[[Mapping[str, Any]], Mapping[str, Any]] | None = None,
        *,
        min_interval_seconds: int = 60,
    ) -> None:
        if min_interval_seconds < 1:
            raise ValueError("min_interval_seconds must be positive.")
        self._model_call = model_call
        self._min_interval_seconds = min_interval_seconds
        self._last_candle_id: str | None = None
        self._last_call_at: datetime | None = None

    def analyse(self, context: MarketContext) -> AIResult:
        context.validate()
        if not context.session_allowed or not context.high_impact_news_clear:
            return AIResult(AIDecision.WAIT, 0.0, "Session or news filter blocks trading.", "Wait for an allowed window.", context.completed_m15_candle_id)
        if context.completed_m15_candle_id == self._last_candle_id:
            return AIResult(AIDecision.WAIT, 0.0, "This completed candle was already analysed.", "Wait for the next completed M15 candle.", context.completed_m15_candle_id)
        now = context.observed_at.astimezone(timezone.utc)
        if self._last_call_at and (now - self._last_call_at).total_seconds() < self._min_interval_seconds:
            return AIResult(AIDecision.WAIT, 0.0, "AI analysis cooldown is active.", "Wait for the next eligible analysis window.", context.completed_m15_candle_id)
        if self._model_call is None:
            return AIResult(AIDecision.WAIT, 0.0, "AI provider is not configured.", "Connect and validate a provider before enabling AI mode.", context.completed_m15_candle_id)

        payload = context.compact_payload()
        self._last_candle_id = context.completed_m15_candle_id
        self._last_call_at = now
        raw = self._model_call(payload)
        result = self._parse_result(raw, context.completed_m15_candle_id)
        return result

    @staticmethod
    def _parse_result(raw: Mapping[str, Any], candle_id: str) -> AIResult:
        if not isinstance(raw, Mapping):
            raise ValueError("AI provider must return a JSON object.")
        try:
            decision = AIDecision(str(raw["decision"]).upper())
            confidence = float(raw["confidence"])
            rationale = str(raw["rationale"])
            invalidation = str(raw["invalidation"])
        except (KeyError, TypeError, ValueError) as exc:
            raise ValueError("AI response does not match the required decision schema.") from exc
        if not 0.0 <= confidence <= 1.0:
            raise ValueError("AI confidence must be between 0 and 1.")
        if len(rationale) > 500 or len(invalidation) > 300:
            raise ValueError("AI explanation exceeds the accepted size.")
        return AIResult(decision, confidence, rationale, invalidation, candle_id)


AI_SYSTEM_INSTRUCTIONS = """You are a cautious EUR/USD trading-analysis component.
Use only the supplied completed-candle summaries and indicators. Never invent
prices, candles, indicators, news status, or broker/account state. If evidence
is missing, conflicting, stale, or weak, return WAIT. Do not calculate position
size, change risk limits, request credentials, call broker tools, or submit
orders. Return only JSON with keys decision (BUY|SELL|WAIT), confidence
(number 0..1), rationale (<=500 chars), invalidation (<=300 chars). A BUY or
SELL is only a candidate for a separate deterministic risk gate; it is not an
execution instruction.
"""


def stable_context_hash(context: MarketContext) -> str:
    """Useful for audit/deduplication without storing secrets."""
    encoded = json.dumps(context.compact_payload(), sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(encoded.encode("utf-8")).hexdigest()
