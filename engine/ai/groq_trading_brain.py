"""Groq vision adapter for the POVERTY KILLER autonomous trading brain.

The model analyses a supplied MT5 chart image and returns a structured market
assessment plus the next timeframes/indicators it wants inspected. It never
touches MT5, changes a chart, authorizes risk, or submits an order. Those actions
belong to separately verified Android/Robot and DEMO execution adapters.
"""
from __future__ import annotations

import base64
import json
import math
import os
from typing import Any, Mapping
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

GROQ_CHAT_URL = "https://api.groq.com/openai/v1/chat/completions"
DEFAULT_GROQ_VISION_MODEL = "qwen/qwen3.8-27b"
ALLOWED_TIMEFRAMES = ("M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1", "MN1")
ALLOWED_INDICATORS = (
    "EMA", "SMA", "RSI", "MACD", "ATR", "BOLLINGER_BANDS",
    "STOCHASTIC", "ICHIMOKU", "VWAP", "SUPPORT_RESISTANCE",
)


class GroqVisionTradingBrain:
    """Server-side Groq multimodal client; API key is never sent to Android."""

    def __init__(
        self,
        api_key: str | None = None,
        model: str | None = None,
        timeout_seconds: int = 45,
    ) -> None:
        self._api_key = api_key or os.environ.get("GROQ_API_KEY")
        self.model = model or os.environ.get("GROQ_VISION_MODEL", DEFAULT_GROQ_VISION_MODEL)
        self.timeout_seconds = timeout_seconds
        if not self._api_key:
            raise RuntimeError("GROQ_API_KEY is not configured on the server.")
        if not self.model:
            raise RuntimeError("GROQ_VISION_MODEL cannot be empty.")
        if timeout_seconds < 1:
            raise ValueError("timeout_seconds must be positive.")

    def analyse_chart(
        self,
        jpeg: bytes,
        *,
        symbol: str,
        current_timeframe: str,
        visible_chart_context: Mapping[str, Any] | None = None,
        account_context: Mapping[str, Any] | None = None,
        open_positions: list[Mapping[str, Any]] | None = None,
    ) -> dict[str, Any]:
        if not jpeg or len(jpeg) > 5 * 1024 * 1024:
            raise ValueError("Chart image must be between 1 byte and 5 MiB.")
        normalized_symbol = symbol.strip().upper().replace("/", "")
        timeframe = current_timeframe.strip().upper()
        if normalized_symbol not in {"EURUSD", "EURUSDM"}:
            raise ValueError("This initial trading build is restricted to EUR/USD.")
        if timeframe not in ALLOWED_TIMEFRAMES:
            raise ValueError("Unsupported MT5 timeframe.")

        encoded = base64.b64encode(jpeg).decode("ascii")
        context = {
            "symbol": "EURUSD",
            "current_timeframe": timeframe,
            "visible_chart_context": dict(visible_chart_context or {}),
            "account_context": dict(account_context or {}),
            "open_positions": list(open_positions or []),
            "allowed_timeframes": list(ALLOWED_TIMEFRAMES),
            "allowed_indicators": list(ALLOWED_INDICATORS),
        }
        instructions = (
            "You are the autonomous professional EUR/USD trader brain for POVERTY KILLER. "
            "Inspect the supplied MT5 screenshot and context. You may request any supported "
            "timeframe and any listed indicator for further inspection. Choose the next scan "
            "steps yourself; do not assume the current timeframe is always best. Consider "
            "multi-timeframe structure, volatility, trend, momentum, support/resistance, "
            "liquidity and price action. Request only indicators that add useful evidence. "
            "Do not invent prices, indicator readings, account facts, or unseen candles. "
            "If the image/context is insufficient, set decision WAIT and explain what to inspect. "
            "A BUY/SELL is only a proposal: an independent risk gate and DEMO execution adapter "
            "must approve it. Never claim an order was placed. Return JSON only with keys: "
            "decision (BUY/SELL/WAIT), confidence (0..1), rationale, invalidation, "
            "requested_timeframes (array from allowed_timeframes), requested_indicators "
            "(array from allowed_indicators), entry_price, stop_loss, take_profit, "
            "suggested_lot. BUY/SELL requires positive entry, stop_loss and take_profit; "
            "otherwise WAIT. "
            "Context JSON: " + json.dumps(context, separators=(",", ":"), ensure_ascii=True)
        )
        body = {
            "model": self.model,
            "messages": [{
                "role": "user",
                "content": [
                    {"type": "text", "text": instructions},
                    {"type": "image_url", "image_url": {
                        "url": "data:image/jpeg;base64," + encoded
                    }},
                ],
            }],
            "temperature": 0.2,
            "max_completion_tokens": 1200,
            "stream": False,
            "response_format": {"type": "json_object"},
        }
        request = Request(
            GROQ_CHAT_URL,
            data=json.dumps(body).encode("utf-8"),
            headers={
                "Authorization": "Bearer " + self._api_key,
                "Content-Type": "application/json",
            },
            method="POST",
        )
        try:
            with urlopen(request, timeout=self.timeout_seconds) as response:
                payload = json.loads(response.read().decode("utf-8"))
        except HTTPError as exc:
            # Never include authorization headers or secrets in errors.
            detail = exc.read().decode("utf-8", errors="replace")[:300]
            raise RuntimeError(f"Groq API returned HTTP {exc.code}: {detail}") from None
        except (URLError, TimeoutError, OSError) as exc:
            raise RuntimeError(f"Groq API connection failed: {type(exc).__name__}") from None

        try:
            raw = payload["choices"][0]["message"]["content"]
            result = json.loads(raw)
        except (KeyError, IndexError, TypeError, json.JSONDecodeError):
            raise ValueError("Groq returned no valid JSON trading assessment.") from None
        return self._validate_result(result)


    @staticmethod
    def _validate_result(result: Mapping[str, Any]) -> dict[str, Any]:
        if not isinstance(result, Mapping):
            raise ValueError("Groq response must be a JSON object.")
        decision = str(result.get("decision", "")).upper()
        if decision not in {"BUY", "SELL", "WAIT"}:
            raise ValueError("Groq returned an unsupported trading decision.")
        try:
            confidence = float(result.get("confidence"))
        except (TypeError, ValueError):
            raise ValueError("Groq confidence is missing or invalid.") from None
        if not math.isfinite(confidence) or not 0 <= confidence <= 1:
            raise ValueError("Groq confidence must be between 0 and 1.")
        timeframes = result.get("requested_timeframes", [])
        indicators = result.get("requested_indicators", [])
        if not isinstance(timeframes, list) or not isinstance(indicators, list):
            raise ValueError("Requested timeframes and indicators must be arrays.")
        if any(str(item).upper() not in ALLOWED_TIMEFRAMES for item in timeframes):
            raise ValueError("Groq requested an unsupported timeframe.")
        if any(str(item).upper() not in ALLOWED_INDICATORS for item in indicators):
            raise ValueError("Groq requested an unsupported indicator.")
        normalized = dict(result)
        normalized["decision"] = decision
        normalized["confidence"] = confidence
        normalized["requested_timeframes"] = list(dict.fromkeys(str(x).upper() for x in timeframes))
        normalized["requested_indicators"] = list(dict.fromkeys(str(x).upper() for x in indicators))
        for field in ("entry_price", "stop_loss", "take_profit"):
            value = normalized.get(field)
            if value is not None:
                try:
                    number = float(value)
                except (TypeError, ValueError):
                    raise ValueError(f"{field} must be a positive number or null.") from None
                if not math.isfinite(number) or number <= 0:
                    raise ValueError(f"{field} must be a positive number or null.")
                normalized[field] = number
        if decision != "WAIT" and any(normalized.get(k) is None for k in ("entry_price", "stop_loss", "take_profit")):
            raise ValueError("BUY/SELL requires entry, stop-loss and take-profit.")
        if decision == "WAIT":
            normalized["entry_price"] = None
            normalized["stop_loss"] = None
            normalized["take_profit"] = None
            normalized["suggested_lot"] = None
        return normalized
