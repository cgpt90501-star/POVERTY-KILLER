import pytest

from engine.ai.groq_trading_brain import (
    ALLOWED_INDICATORS,
    ALLOWED_TIMEFRAMES,
    DEFAULT_GROQ_VISION_MODEL,
    GroqVisionTradingBrain,
)


def valid_result(**overrides):
    value = {
        "decision": "BUY",
        "confidence": 0.84,
        "rationale": "Trend and structure agree.",
        "invalidation": "Break below the confirmed swing low.",
        "requested_timeframes": ["H4", "H1", "M15"],
        "requested_indicators": ["EMA", "RSI", "ATR", "SUPPORT_RESISTANCE"],
        "entry_price": 1.08,
        "stop_loss": 1.078,
        "take_profit": 1.084,
        "suggested_lot": None,
    }
    value.update(overrides)
    return value


def test_groq_vision_default_model_and_dynamic_capabilities():
    assert DEFAULT_GROQ_VISION_MODEL == "qwen/qwen3.8-27b"
    assert {"M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1", "MN1"} <= set(ALLOWED_TIMEFRAMES)
    assert {"EMA", "RSI", "MACD", "ATR", "ICHIMOKU"} <= set(ALLOWED_INDICATORS)


def test_groq_accepts_ai_selected_timeframes_and_indicators():
    result = GroqVisionTradingBrain._validate_result(valid_result(
        requested_timeframes=["H4", "H1", "M5", "H4"],
        requested_indicators=["EMA", "MACD", "RSI"],
    ))
    assert result["requested_timeframes"] == ["H4", "H1", "M5"]
    assert result["requested_indicators"] == ["EMA", "MACD", "RSI"]


def test_groq_rejects_unavailable_timeframe_or_indicator():
    with pytest.raises(ValueError, match="unsupported timeframe"):
        GroqVisionTradingBrain._validate_result(valid_result(requested_timeframes=["TICK"]))
    with pytest.raises(ValueError, match="unsupported indicator"):
        GroqVisionTradingBrain._validate_result(valid_result(requested_indicators=["MAGIC"]))


def test_groq_wait_cannot_carry_order_prices():
    result = GroqVisionTradingBrain._validate_result(valid_result(
        decision="WAIT",
        entry_price=1.08,
        stop_loss=1.07,
        take_profit=1.09,
        suggested_lot=0.1,
    ))
    assert result["decision"] == "WAIT"
    assert result["entry_price"] is None
    assert result["stop_loss"] is None
    assert result["take_profit"] is None
    assert result["suggested_lot"] is None


def test_groq_directional_decision_requires_protective_prices():
    with pytest.raises(ValueError, match="requires entry"):
        GroqVisionTradingBrain._validate_result(valid_result(stop_loss=None))


def test_groq_rejects_invalid_confidence():
    with pytest.raises(ValueError, match="confidence"):
        GroqVisionTradingBrain._validate_result(valid_result(confidence=1.5))
