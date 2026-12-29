from datetime import datetime, timedelta, timezone
import base64
import json

import pytest

from engine.ai.groq_vision_provider import (
    DEFAULT_GROQ_VISION_MODEL,
    GroqVisionProvider,
    MAX_IMAGE_BYTES,
)


def jpeg():
    return b"\xff\xd8\xff" + b"chart-bytes"


def model_response(**overrides):
    value = {
        "decision": "BUY",
        "confidence": 0.84,
        "symbol": "EURUSDm",
        "timeframe": "H1",
        "rationale": "Visible bullish retest with supporting momentum.",
        "invalidation": "The setup fails below the marked swing low.",
        "entry_price": 1.0812,
        "stop_loss": 1.0798,
        "take_profit": 1.0840,
        "requested_timeframes": ["H4", "M15", "invalid"],
        "requested_indicators": ["EMA", "RSI", "unknown"],
    }
    value.update(overrides)
    return value


def fake_transport_for(payload, captured):
    def transport(request, timeout):
        captured["url"] = request.full_url
        captured["headers"] = dict(request.header_items())
        captured["timeout"] = timeout
        captured["payload"] = json.loads(request.data.decode("utf-8"))
        return json.dumps({
            "choices": [{"message": {"content": json.dumps(payload)}}]
        }).encode("utf-8")
    return transport


def test_groq_vision_uses_server_key_and_multimodal_qwen_payload():
    captured = {}
    provider = GroqVisionProvider(
        api_key="server-secret",
        transport=fake_transport_for(model_response(), captured),
    )
    now = datetime.now(timezone.utc)
    result = provider.analyse(jpeg(), captured_at=now, timeframe_hint="M15")

    assert result.decision == "BUY"
    assert result.symbol == "EURUSD"
    assert result.timeframe == "H1"
    assert result.requested_timeframes == ("H4", "M15")
    assert result.requested_indicators == ("EMA", "RSI")
    assert result.provider_ready is True
    assert captured["payload"]["model"] == DEFAULT_GROQ_VISION_MODEL
    assert captured["payload"]["response_format"]["json_schema"]["strict"] is True
    content = captured["payload"]["messages"][1]["content"]
    image_url = content[1]["image_url"]["url"]
    assert image_url.startswith("data:image/jpeg;base64,")
    assert base64.b64decode(image_url.split(",", 1)[1]) == jpeg()
    assert captured["headers"]["Authorization"] == "Bearer server-secret"



def test_existing_isaac_groq_key_binding_is_accepted(monkeypatch):
    monkeypatch.delenv("GROQ_API_KEY", raising=False)
    monkeypatch.setenv("GROQ_KEY", "shared-server-secret")
    captured = {}
    provider = GroqVisionProvider(
        transport=fake_transport_for(model_response(), captured),
    )
    result = provider.analyse(jpeg(), captured_at=datetime.now(timezone.utc))
    assert result.provider_ready is True
    assert captured["headers"]["Authorization"] == "Bearer shared-server-secret"


def test_missing_server_key_fails_closed():
    with pytest.raises(RuntimeError, match="GROQ_API_KEY"):
        GroqVisionProvider(api_key="")


@pytest.mark.parametrize("image", [b"", b"not-jpeg", None])
def test_invalid_image_is_rejected_before_network(image):
    provider = GroqVisionProvider(api_key="server-secret", transport=lambda *_: b"{}")
    with pytest.raises(ValueError):
        provider.analyse(image, captured_at=datetime.now(timezone.utc))


def test_oversized_image_is_rejected():
    provider = GroqVisionProvider(api_key="server-secret", transport=lambda *_: b"{}")
    image = b"\xff\xd8\xff" + b"x" * MAX_IMAGE_BYTES
    with pytest.raises(ValueError, match="20 MB"):
        provider.analyse(image, captured_at=datetime.now(timezone.utc))


def test_stale_frame_is_rejected():
    provider = GroqVisionProvider(api_key="server-secret", transport=lambda *_: b"{}")
    with pytest.raises(ValueError, match="stale"):
        provider.analyse(
            jpeg(),
            captured_at=datetime.now(timezone.utc) - timedelta(minutes=3),
        )


def test_non_eurusd_visible_chart_is_reduced_to_wait():
    provider = GroqVisionProvider(
        api_key="server-secret",
        transport=fake_transport_for(model_response(symbol="GBPUSD"), {}),
    )
    result = provider.analyse(jpeg(), captured_at=datetime.now(timezone.utc))
    assert result.decision == "WAIT"
    assert result.symbol == ""
    assert result.entry_price is None


def test_unsupported_timeframe_is_reduced_to_wait():
    provider = GroqVisionProvider(
        api_key="server-secret",
        transport=fake_transport_for(model_response(timeframe="TICK"), {}),
    )
    result = provider.analyse(jpeg(), captured_at=datetime.now(timezone.utc))
    assert result.decision == "WAIT"
    assert result.timeframe == ""


def test_directional_result_without_protective_levels_becomes_wait():
    provider = GroqVisionProvider(
        api_key="server-secret",
        transport=fake_transport_for(model_response(stop_loss=None), {}),
    )
    result = provider.analyse(jpeg(), captured_at=datetime.now(timezone.utc))
    assert result.decision == "WAIT"
    assert result.stop_loss is None
    assert result.take_profit is None


def test_wait_result_never_contains_order_levels():
    provider = GroqVisionProvider(
        api_key="server-secret",
        transport=fake_transport_for(model_response(decision="WAIT"), {}),
    )
    result = provider.analyse(jpeg(), captured_at=datetime.now(timezone.utc))
    assert result.decision == "WAIT"
    assert result.entry_price is None
    assert result.stop_loss is None
    assert result.take_profit is None


def test_groq_error_is_not_misreported_as_a_trade_decision():
    def fail_transport(*_):
        raise RuntimeError("Groq API connection failed: TimeoutError")

    provider = GroqVisionProvider(api_key="server-secret", transport=fail_transport)
    with pytest.raises(RuntimeError, match="connection failed"):
        provider.analyse(jpeg(), captured_at=datetime.now(timezone.utc))
