"""POVERTY KILLER autonomous AI decision adapter.

OpenAI model: gpt-6.1-terra (configured by OPENAI_MODEL).
Credential: OPENAI_API_KEY environment secret (never commit it).

This module:
- accepts compact market context from the shared MT5/cTrader market gateway;
- makes at most one AI request every 150 seconds (2.5 minutes);
- permits repeated analysis during the same M15 candle, using a new observation slot;
- caps a 12-hour run at 288 requests;
- asks OpenAI for a strict, machine-readable trade plan;
- never connects to a broker or submits orders.

The backend must persist request timestamps across restarts before production.
Every BUY/SELL plan must pass the independent risk gate and DEMO-only
execution service. The model's proposed lot is a suggestion, never authority.
"""
from __future__ import annotations

from collections import deque
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from enum import Enum
import json
import math
import os
import time
from typing import Any, Callable, Mapping
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


DEFAULT_OPENAI_MODEL = "gpt-6.1-terra"
ANALYSIS_INTERVAL_SECONDS = 150
SESSION_WINDOW_SECONDS = 12 * 60 * 60
MAX_REQUESTS_PER_12_HOURS = 288
OPENAI_RESPONSES_URL = "https://api.openai.com/v1/responses"


class AIDecision(str, Enum):
    BUY = "BUY"
    SELL = "SELL"
    WAIT = "WAIT"


@dataclass(frozen=True)
class MarketContext:
    """Compact, validated snapshot created from the shared market-data cache."""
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
    account_equity: float | None = None
    account_currency: str | None = None
    pip_value_per_lot: float | None = None
    broker_min_lot: float | None = None
    broker_max_lot: float | None = None
    broker_lot_step: float | None = None

    def validate(self) -> None:
        if self.symbol.replace("/", "").upper() != "EURUSD":
            raise ValueError("AI analysis is restricted to EUR/USD.")
        if not self.completed_m15_candle_id:
            raise ValueError("A completed M15 candle identifier is required.")
        if self.observed_at.tzinfo is None:
            raise ValueError("observed_at must be timezone-aware.")
        if not _finite_positive(self.bid) or not _finite_positive(self.ask):
            raise ValueError("A valid positive bid and ask are required.")
        if self.bid > self.ask:
            raise ValueError("Bid cannot exceed ask.")
        if not _finite_nonnegative(self.spread_pips):
            raise ValueError("Spread must be a non-negative pip value.")
        if not self.data_fresh:
            raise ValueError("Stale market context cannot be analysed.")
        if not self.demo_account_verified:
            raise ValueError("Verified DEMO account identity is required.")
        if self.account_equity is not None and not _finite_positive(self.account_equity):
            raise ValueError("Account equity must be positive when supplied.")

    def compact_payload(self) -> dict[str, Any]:
        self.validate()
        return {
            "symbol": "EURUSD",
            "completed_m15_candle_id": self.completed_m15_candle_id,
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
            "account": {
                "equity": self.account_equity,
                "currency": self.account_currency,
                "pip_value_per_lot": self.pip_value_per_lot,
                "broker_min_lot": self.broker_min_lot,
                "broker_max_lot": self.broker_max_lot,
                "broker_lot_step": self.broker_lot_step,
            },
        }


@dataclass(frozen=True)
class AIResult:
    decision: AIDecision
    confidence: float
    rationale: str
    invalidation: str
    source_candle_id: str
    entry_price: float | None = None
    stop_loss: float | None = None
    take_profit: float | None = None
    suggested_lot: float | None = None
    setup_strength: str = "unknown"
    input_tokens: int = 0
    output_tokens: int = 0


def _finite_positive(value: Any) -> bool:
    try:
        number = float(value)
        return math.isfinite(number) and number > 0
    except (TypeError, ValueError):
        return False


def _finite_nonnegative(value: Any) -> bool:
    try:
        number = float(value)
        return math.isfinite(number) and number >= 0
    except (TypeError, ValueError):
        return False


def _optional_positive(value: Any, field: str) -> float | None:
    if value is None:
        return None
    if not _finite_positive(value):
        raise ValueError(f"{field} must be positive when supplied.")
    return float(value)


class OpenAIResponsesClient:
    """Small stdlib HTTP adapter. Reads the key only from the server environment."""

    def __init__(
        self,
        api_key: str | None = None,
        model: str | None = None,
        timeout_seconds: int = 30,
    ) -> None:
        self._api_key = api_key or os.environ.get("OPENAI_API_KEY")
        self.model = model or os.environ.get("OPENAI_MODEL", DEFAULT_OPENAI_MODEL)
        self.timeout_seconds = timeout_seconds
        if not self._api_key:
            raise RuntimeError("OPENAI_API_KEY is not configured on the server.")
        if not self.model:
            raise RuntimeError("OPENAI_MODEL cannot be empty.")

    def __call__(self, market: Mapping[str, Any]) -> Mapping[str, Any]:
        body = {
            "model": self.model,
            "store": False,
            "max_output_tokens": 350,
            "instructions": AI_SYSTEM_INSTRUCTIONS,
            "input": [{
                "role": "user",
                "content": [{
                    "type": "input_text",
                    "text": json.dumps(market, separators=(",", ":"), ensure_ascii=True),
                }],
            }],
            "text": {
                "format": {
                    "type": "json_schema",
                    "name": "poverty_killer_trade_plan",
                    "strict": True,
                    "schema": AI_RESPONSE_SCHEMA,
                }
            },
        }
        request = Request(
            OPENAI_RESPONSES_URL,
            data=json.dumps(body).encode("utf-8"),
            headers={
                "Authorization": f"Bearer {self._api_key}",
                "Content-Type": "application/json",
            },
            method="POST",
        )
        try:
            with urlopen(request, timeout=self.timeout_seconds) as response:
                response_data = json.loads(response.read().decode("utf-8"))
        except HTTPError as exc:
            # Do not include request headers or secrets in raised/logged messages.
            detail = exc.read().decode("utf-8", errors="replace")[:500]
            raise RuntimeError(f"OpenAI API returned HTTP {exc.code}: {detail}") from None
        except (URLError, TimeoutError, OSError) as exc:
            raise RuntimeError(f"OpenAI API connection failed: {type(exc).__name__}") from None

        text_parts: list[str] = []
        for item in response_data.get("output", []):
            if item.get("type") == "message":
                for part in item.get("content", []):
                    if part.get("type") == "output_text" and isinstance(part.get("text"), str):
                        text_parts.append(part["text"])
        if not text_parts:
            raise ValueError("OpenAI response contained no structured output.")
        parsed = json.loads("".join(text_parts))
        usage = response_data.get("usage") or {}
        parsed["_usage"] = {
            "input_tokens": int(usage.get("input_tokens", 0) or 0),
            "output_tokens": int(usage.get("output_tokens", 0) or 0),
        }
        return parsed


AI_RESPONSE_SCHEMA = {
    "type": "object",
    "additionalProperties": False,
    "properties": {
        "decision": {"type": "string", "enum": ["BUY", "SELL", "WAIT"]},
        "confidence": {"type": "number", "minimum": 0, "maximum": 1},
        "setup_strength": {"type": "string", "enum": ["weak", "moderate", "strong", "unknown"]},
        "rationale": {"type": "string"},
        "invalidation": {"type": "string"},
        "entry_price": {"type": ["number", "null"]},
        "stop_loss": {"type": ["number", "null"]},
        "take_profit": {"type": ["number", "null"]},
        "suggested_lot": {"type": ["number", "null"]},
    },
    "required": [
        "decision", "confidence", "setup_strength", "rationale", "invalidation",
        "entry_price", "stop_loss", "take_profit", "suggested_lot",
    ],
}


AI_SYSTEM_INSTRUCTIONS = """You are the autonomous EUR/USD market-analysis brain for POVERTY KILLER.
Analyse the supplied market snapshot as a careful professional trader. Use the
provided H4, H1 and M15 summaries, candles, indicators, spread and account/broker
facts. Do not invent missing market facts, prices, news, account data or broker
constraints. Decide BUY, SELL or WAIT independently. WAIT is a valid decision;
do not force trades. For BUY/SELL, provide a plausible entry, protective stop,
target and a suggested lot only when the supplied account equity, account
currency, pip value and broker lot constraints are sufficient. If sizing facts
are missing or currency conversion is uncertain, set suggested_lot to null.
Prefer protecting capital over forcing a trade. The AI suggestion is not an
execution authorization: a separate deterministic server risk gate must verify
the chosen size, stop distance, margin, daily limits, DEMO status and broker
rules. Never request API keys or passwords, never call broker tools, and never
claim an order was placed. Return only the required JSON schema."""


class AITradingEngine:
    """150-second AI cadence with a rolling 12-hour request ceiling."""

    def __init__(
        self,
        model_call: Callable[[Mapping[str, Any]], Mapping[str, Any]] | None = None,
        *,
        min_interval_seconds: int = ANALYSIS_INTERVAL_SECONDS,
        max_requests_per_12_hours: int = MAX_REQUESTS_PER_12_HOURS,
    ) -> None:
        if min_interval_seconds < 1 or max_requests_per_12_hours < 1:
            raise ValueError("AI cadence and request limit must be positive.")
        self._model_call = model_call
        self._min_interval_seconds = min_interval_seconds
        self._max_requests = max_requests_per_12_hours
        self._call_times: deque[datetime] = deque()
        self._last_call_at: datetime | None = None

    def analyse(self, context: MarketContext) -> AIResult:
        context.validate()
        if not context.session_allowed or not context.high_impact_news_clear:
            return self._wait(context, "Session or high-impact news filter blocks a new entry.")
        if self._model_call is None:
            return self._wait(context, "AI provider is not configured.")
        now = context.observed_at.astimezone(timezone.utc)
        cutoff = now - timedelta(seconds=SESSION_WINDOW_SECONDS)
        while self._call_times and self._call_times[0] <= cutoff:
            self._call_times.popleft()
        if self._last_call_at and (now - self._last_call_at).total_seconds() < self._min_interval_seconds:
            return self._wait(context, "The 150-second AI analysis interval has not elapsed.")
        if len(self._call_times) >= self._max_requests:
            return self._wait(context, "The rolling 12-hour AI request limit has been reached.")

        # Record only after a provider call starts. A failed request still counts
        # against the cadence to prevent rapid retry loops and unexpected spend.
        self._last_call_at = now
        self._call_times.append(now)
        raw = self._model_call(context.compact_payload())
        return self._parse_result(raw, context.completed_m15_candle_id)

    @staticmethod
    def _wait(context: MarketContext, reason: str) -> AIResult:
        return AIResult(
            AIDecision.WAIT, 0.0, reason, "Wait for the next eligible analysis.",
            context.completed_m15_candle_id,
        )

    @staticmethod
    def _parse_result(raw: Mapping[str, Any], candle_id: str) -> AIResult:
        if not isinstance(raw, Mapping):
            raise ValueError("AI provider must return a JSON object.")
        try:
            decision = AIDecision(str(raw["decision"]).upper())
            confidence = float(raw["confidence"])
            rationale = str(raw["rationale"])
            invalidation = str(raw["invalidation"])
            strength = str(raw["setup_strength"])
            entry = _optional_positive(raw.get("entry_price"), "entry_price")
            stop = _optional_positive(raw.get("stop_loss"), "stop_loss")
            target = _optional_positive(raw.get("take_profit"), "take_profit")
            lot = _optional_positive(raw.get("suggested_lot"), "suggested_lot")
        except (KeyError, TypeError, ValueError) as exc:
            raise ValueError("AI response does not match the required trade-plan schema.") from exc
        if not math.isfinite(confidence) or not 0.0 <= confidence <= 1.0:
            raise ValueError("AI confidence must be between 0 and 1.")
        if strength not in {"weak", "moderate", "strong", "unknown"}:
            raise ValueError("Invalid setup strength.")
        if len(rationale) > 500 or len(invalidation) > 300:
            raise ValueError("AI explanation exceeds the accepted size.")
        if decision == AIDecision.WAIT:
            entry = stop = target = lot = None
        elif entry is None or stop is None or target is None:
            raise ValueError("BUY/SELL decisions require entry, stop loss and take profit.")
        usage = raw.get("_usage") if isinstance(raw.get("_usage"), Mapping) else {}
        return AIResult(
            decision, confidence, rationale, invalidation, candle_id,
            entry, stop, target, lot, strength,
            int(usage.get("input_tokens", 0) or 0),
            int(usage.get("output_tokens", 0) or 0),
        )


def create_configured_ai_engine() -> AITradingEngine:
    """Create the selected OpenAI engine; key is read from server environment."""
    client = OpenAIResponsesClient()
    return AITradingEngine(model_call=client)


def estimate_standard_api_cost_usd(input_tokens: int, output_tokens: int) -> float:
    """Estimate gpt-6.1-terra standard text-token cost; images/tools may add cost."""
    if input_tokens < 0 or output_tokens < 0:
        raise ValueError("Token counts cannot be negative.")
    return (input_tokens * 1.00 + output_tokens * 5.00) / 1_000_000


def request_budget_for_12_hours() -> int:
    """Expected maximum at a 150-second cadence: 288 calls per 12 hours."""
    return MAX_REQUESTS_PER_12_HOURS
