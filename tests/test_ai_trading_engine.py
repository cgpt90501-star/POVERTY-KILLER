from datetime import datetime, timedelta, timezone

import pytest

from engine.ai.ai_trading_engine import (
    AITradingEngine,
    AIDecision,
    MarketContext,
    estimate_standard_api_cost_usd,
    request_budget_for_12_hours,
)


def context(at, candle="m15-2026-12-26T10:00Z"):
    return MarketContext(
        symbol="EURUSD",
        completed_m15_candle_id=candle,
        observed_at=at,
        bid=1.08000,
        ask=1.08012,
        spread_pips=1.2,
        m15_summary={"trend": "bullish", "last_closed": "valid"},
        h1_summary={"trend": "bullish"},
        h4_summary={"trend": "neutral"},
        indicators={"rsi14": 54.0, "ema50": 1.079, "ema200": 1.078},
        session_allowed=True,
        high_impact_news_clear=True,
        data_fresh=True,
        demo_account_verified=True,
        account_equity=1000.0,
        account_currency="USD",
        pip_value_per_lot=10.0,
        broker_min_lot=0.01,
        broker_max_lot=100.0,
        broker_lot_step=0.01,
    )


def decision(**overrides):
    value = {
        "decision": "BUY",
        "confidence": 0.82,
        "setup_strength": "strong",
        "rationale": "Aligned trend and confirmed retest.",
        "invalidation": "Close below retest low.",
        "entry_price": 1.08012,
        "stop_loss": 1.07850,
        "take_profit": 1.08336,
        "suggested_lot": 0.05,
        "_usage": {"input_tokens": 1200, "output_tokens": 160},
    }
    value.update(overrides)
    return value


def test_ai_can_reanalyse_same_m15_candle_after_150_seconds():
    calls = []
    engine = AITradingEngine(lambda payload: calls.append(payload) or decision())
    start = datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc)
    first = engine.analyse(context(start))
    second = engine.analyse(context(start + timedelta(seconds=150)))
    assert first.decision is AIDecision.BUY
    assert second.decision is AIDecision.BUY
    assert len(calls) == 2


def test_ai_blocks_call_before_150_seconds():
    calls = []
    engine = AITradingEngine(lambda payload: calls.append(payload) or decision())
    start = datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc)
    engine.analyse(context(start))
    result = engine.analyse(context(start + timedelta(seconds=149)))
    assert result.decision is AIDecision.WAIT
    assert len(calls) == 1


def test_ai_waits_when_demo_is_not_verified():
    engine = AITradingEngine(lambda payload: decision())
    ctx = context(datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc))
    object.__setattr__(ctx, "demo_account_verified", False)
    with pytest.raises(ValueError):
        engine.analyse(ctx)


def test_wait_decision_cannot_carry_order_levels():
    result = AITradingEngine._parse_result(
        decision(decision="WAIT", entry_price=1.08, stop_loss=1.07,
                 take_profit=1.09, suggested_lot=0.1),
        "candle-1",
    )
    assert result.decision is AIDecision.WAIT
    assert result.entry_price is None
    assert result.suggested_lot is None


def test_terra_cost_estimate_uses_published_standard_rates():
    assert estimate_standard_api_cost_usd(2000, 500) == pytest.approx(0.0045)


def test_12_hour_request_ceiling_matches_150_second_cadence():
    assert request_budget_for_12_hours() == 288


def test_invalid_sideways_or_nonpositive_market_values_are_rejected():
    ctx = context(datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc))
    object.__setattr__(ctx, "bid", 0)
    with pytest.raises(ValueError):
        ctx.validate()
