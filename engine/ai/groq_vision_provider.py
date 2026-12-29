"""Secure Groq multimodal chart-analysis adapter for POVERTY KILLER.

This module is server-side only. GROQ_API_KEY is read from the server
environment and is never returned to the Android client or logged. The
adapter analyses an in-memory MT5 screenshot and returns a proposal only;
it has no broker or order-execution capability.
"""
from __future__ import annotations

import base64
from dataclasses import dataclass
from datetime import datetime, timezone
import json
import math
import os
from typing import Any, Callable, Mapping
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


GROQ_CHAT_COMPLETIONS_URL = "https://api.groq.com/openai/v1/chat/completions"
DEFAULT_GROQ_VISION_MODEL = "qwen/qwen3.8-27b"
MAX_IMAGE_BYTES = 20 * 1024 * 1024
MAX_PROMPT_CHARS = 2_000
MAX_EXPLANATION_CHARS = 1_000
SUPPORTED_TIMEFRAMES = frozenset({"M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1", "MN1"})
SUPPORTED_INDICATORS = frozenset({
    "EMA", "SMA", "RSI", "MACD", "ATR", "BOLLINGER_BANDS",
    "STOCHASTIC", "ICHIMOKU", "VWAP", "SUPPORT_RESISTANCE",
})


VISION_RESPONSE_SCHEMA: dict[str, Any] = {
    "type": "object",
    "additionalProperties": False,
    "properties": {
        "decision": {"type": "string", "enum": ["BUY", "SELL", "WAIT"]},
        "confidence": {"type": "number", "minimum": 0, "maximum": 1},
        "symbol": {"type": "string"},
        "timeframe": {"type": "string"},
        "rationale": {"type": "string"},
        "invalidation": {"type": "string"},
        "entry_price": {"type": ["number", "null"]},
        "stop_loss": {"type": ["number", "null"]},
        "take_profit": {"type": ["number", "null"]},
        "requested_timeframes": {
            "type": "array", "items": {"type": "string"},
        },
        "requested_indicators": {
            "type": "array", "items": {"type": "string"},
        },
    },
    "required": [
        "decision", "confidence", "symbol", "timeframe", "rationale",
        "invalidation", "entry_price", "stop_loss", "take_profit",
        "requested_timeframes", "requested_indicators",
    ],
}


@dataclass(frozen=True)
class GroqVisionResult:
    decision: str
    confidence: float
    symbol: str
    timeframe: str
    rationale: str
    invalidation: str
    entry_price: float | None
    stop_loss: float | None
    take_profit: float | None
    requested_timeframes: tuple[str, ...]
    requested_indicators: tuple[str, ...]
    provider_ready: bool
    observed_at: str


def _positive_or_none(value: Any, field: str) -> float | None:
    if value is None:
        return None
    if isinstance(value, bool):
        raise ValueError(f"{field} must be a positive number or null.")
    try:
        number = float(value)
    except (TypeError, ValueError):
        raise ValueError(f"{field} must be a positive number or null.") from None
    if not math.isfinite(number) or number <= 0:
        raise ValueError(f"{field} must be a positive number or null.")
    return number


def _allowed_list(values: Any, allowed: frozenset[str]) -> tuple[str, ...]:
    if not isinstance(values, list):
        raise ValueError("AI requested values must be arrays.")
    result: list[str] = []
    for item in values:
        if not isinstance(item, str):
            continue
        normalized = item.strip().upper()
        if normalized in allowed and normalized not in result:
            result.append(normalized)
    return tuple(result)


class GroqVisionProvider:
    """Calls Groq vision from a trusted server process; never executes trades."""

    def __init__(
        self,
        api_key: str | None = None,
        model: str | None = None,
        timeout_seconds: int = 35,
        transport: Callable[[Request, int], bytes] | None = None,
    ) -> None:
        # ISAAC-AI stores the existing Groq credential under GROQ_KEY.
        # Accept that same server-side binding name here so a separately
        # deployed POVERTY KILLER vision worker can reuse it without changing
        # ISAAC-AI or placing the credential in the Android application.
        self._api_key = api_key or os.environ.get("GROQ_API_KEY") or os.environ.get("GROQ_KEY")
        self.model = model or os.environ.get("GROQ_VISION_MODEL", DEFAULT_GROQ_VISION_MODEL)
        self.timeout_seconds = timeout_seconds
        self._transport = transport or self._http_transport
        if not self._api_key:
            raise RuntimeError("GROQ_API_KEY (or the compatible GROQ_KEY binding) is not configured on the trusted server.")
        if not self.model:
            raise RuntimeError("GROQ_VISION_MODEL cannot be empty.")
        if timeout_seconds < 1:
            raise ValueError("timeout_seconds must be positive.")

    @staticmethod
    def _http_transport(request: Request, timeout_seconds: int) -> bytes:
        try:
            with urlopen(request, timeout=timeout_seconds) as response:
                return response.read()
        except HTTPError as exc:
            detail = exc.read().decode("utf-8", errors="replace")[:400]
            raise RuntimeError(f"Groq API returned HTTP {exc.code}: {detail}") from None
        except (URLError, TimeoutError, OSError) as exc:
            raise RuntimeError(f"Groq API connection failed: {type(exc).__name__}") from None

    def analyse(
        self,
        jpeg: bytes,
        *,
        captured_at: datetime,
        symbol_hint: str = "EURUSD",
        timeframe_hint: str = "",
        instruction: str = "",
        position_context: str = "",
    ) -> GroqVisionResult:
        if not isinstance(jpeg, bytes) or not jpeg:
            raise ValueError("A non-empty JPEG frame is required.")
        if len(jpeg) > MAX_IMAGE_BYTES:
            raise ValueError("The MT5 chart image exceeds Groq's 20 MB image limit.")
        if not jpeg.startswith(b"\xff\xd8\xff"):
            raise ValueError("The supplied MT5 frame is not a JPEG image.")
        if not isinstance(captured_at, datetime) or captured_at.tzinfo is None:
            raise ValueError("captured_at must be timezone-aware.")
        age = (datetime.now(timezone.utc) - captured_at.astimezone(timezone.utc)).total_seconds()
        if age < -5 or age > 120:
            raise ValueError("The MT5 chart frame is stale or has an invalid timestamp.")
        if len(instruction) > MAX_PROMPT_CHARS or len(position_context) > MAX_PROMPT_CHARS:
            raise ValueError("Instruction or position context exceeds the safe input limit.")
        normalized_symbol = symbol_hint.strip().upper().replace("/", "")
        if normalized_symbol not in {"EURUSD", "EURUSDM"}:
            raise ValueError("Only the EUR/USD chart is permitted.")

        prompt = (
            "You are the sole visual market-analysis AI for POVERTY KILLER. "
            "Inspect this live MT5 chart image. Verify the visible instrument and timeframe "
            "from the chart itself; do not trust the supplied symbol hint if it conflicts. "
            "Only EUR/USD is allowed. Read only visible price/action/indicator evidence. "
            "Never invent prices, candles, indicators, news, account facts or broker state. "
            "Choose BUY, SELL or WAIT; WAIT when evidence is unclear or incomplete. "
            "A directional proposal must include positive entry_price, stop_loss and take_profit. "
            "Do not suggest lot size, submit, modify or close orders, or claim execution. "
            "You may request other timeframes and indicators for a later observation; "
            "a requested view is not yet observed. "
            f"Symbol hint: {normalized_symbol}. "
            f"Timeframe hint: {timeframe_hint[:20]}. "
            f"User instruction: {instruction}. "
            f"Position context: {position_context}. "
            "Return JSON matching the supplied schema."
        )
        encoded = base64.b64encode(jpeg).decode("ascii")
        payload = {
            "model": self.model,
            "messages": [
                {
                    "role": "system",
                    "content": (
                        "Be conservative and evidence-led. You are an analyst only, "
                        "not an execution agent. Return schema-conforming JSON."
                    ),
                },
                {
                    "role": "user",
                    "content": [
                        {"type": "text", "text": prompt},
                        {
                            "type": "image_url",
                            "image_url": {"url": f"data:image/jpeg;base64,{encoded}"},
                        },
                    ],
                },
            ],
            "temperature": 0.2,
            "max_completion_tokens": 900,
            "stream": False,
            "response_format": {
                "type": "json_schema",
                "json_schema": {
                    "name": "poverty_killer_mt5_chart_analysis",
                    "strict": True,
                    "schema": VISION_RESPONSE_SCHEMA,
                },
            },
        }
        request = Request(
            GROQ_CHAT_COMPLETIONS_URL,
            data=json.dumps(payload, separators=(",", ":")).encode("utf-8"),
            headers={
                "Authorization": f"Bearer {self._api_key}",
                "Content-Type": "application/json",
            },
            method="POST",
        )
        raw_response = self._transport(request, self.timeout_seconds)
        try:
            response = json.loads(raw_response.decode("utf-8"))
            content = response["choices"][0]["message"]["content"]
            data = json.loads(content)
        except (UnicodeDecodeError, json.JSONDecodeError, KeyError, IndexError, TypeError):
            raise ValueError("Groq returned an invalid chart-analysis response.") from None
        return self._parse(data, captured_at)

    @staticmethod
    def _parse(data: Mapping[str, Any], captured_at: datetime) -> GroqVisionResult:
        if not isinstance(data, Mapping):
            raise ValueError("Groq chart analysis must be a JSON object.")
        decision = str(data.get("decision", "")).upper()
        if decision not in {"BUY", "SELL", "WAIT"}:
            raise ValueError("Groq decision must be BUY, SELL or WAIT.")
        confidence = data.get("confidence")
        if isinstance(confidence, bool):
            raise ValueError("Groq confidence must be between 0 and 1.")
        try:
            confidence = float(confidence)
        except (TypeError, ValueError):
            raise ValueError("Groq confidence must be between 0 and 1.") from None
        if not math.isfinite(confidence) or not 0 <= confidence <= 1:
            raise ValueError("Groq confidence must be between 0 and 1.")
        symbol = str(data.get("symbol", "")).strip().upper().replace("/", "")
        timeframe = str(data.get("timeframe", "")).strip().upper()
        if symbol not in {"EURUSD", "EURUSDM"}:
            decision = "WAIT"
            rationale = "Visible chart is not verified as EUR/USD."
        else:
            rationale = str(data.get("rationale", ""))[:MAX_EXPLANATION_CHARS]
        if timeframe not in SUPPORTED_TIMEFRAMES:
            decision = "WAIT"
            timeframe = ""
            rationale = "Visible chart timeframe is not supported or could not be verified."
        invalidation = str(data.get("invalidation", ""))[:MAX_EXPLANATION_CHARS]
        entry = _positive_or_none(data.get("entry_price"), "entry_price")
        stop = _positive_or_none(data.get("stop_loss"), "stop_loss")
        target = _positive_or_none(data.get("take_profit"), "take_profit")
        if decision == "WAIT":
            entry = stop = target = None
        elif entry is None or stop is None or target is None:
            decision = "WAIT"
            rationale = "Directional analysis lacked complete protective price levels."
            entry = stop = target = None
        return GroqVisionResult(
            decision=decision,
            confidence=confidence if decision != "WAIT" else 0.0,
            symbol="EURUSD" if symbol in {"EURUSD", "EURUSDM"} else "",
            timeframe=timeframe,
            rationale=rationale,
            invalidation=invalidation,
            entry_price=entry,
            stop_loss=stop,
            take_profit=target,
            requested_timeframes=_allowed_list(data.get("requested_timeframes"), SUPPORTED_TIMEFRAMES),
            requested_indicators=_allowed_list(data.get("requested_indicators"), SUPPORTED_INDICATORS),
            provider_ready=True,
            observed_at=captured_at.astimezone(timezone.utc).isoformat(),
        )
