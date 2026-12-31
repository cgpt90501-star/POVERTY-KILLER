from datetime import datetime, timedelta, timezone

import pytest

from engine.ai.decision_risk_gate import (
    AIDecision,
    AIDecisionRiskGate,
    AccountRiskContext,
)


NOW = datetime(2026, 12, 29, 12, 0, tzinfo=timezone.utc)


def proposal(**changes):
    values = dict(
        decision="BUY",
        symbol="EURUSDm",
        confidence=0.82,
        observed_at=NOW,
        entry_price=1.1000,
        stop_loss=1.0990,
        take_profit=1.1020,
    )
    values.update(changes)
    return AIDecision(**values)


def account(**changes):
    values = dict(
        demo_account_verified=True,
        equity=10_000.0,
        selected_lot=0.10,
        broker_min_lot=0.01,
        broker_max_lot=10.0,
        broker_lot_step=0.01,
        pip_value_per_lot=10.0,
        daily_losses=0,
        daily_entries=0,
        daily_equity_change_percent=0.0,
        open_positions=0,
        observed_at=NOW,
    )
    values.update(changes)
    return AccountRiskContext(**values)


def test_ai_decision_passes_risk_gate_without_changing_prices():
    result = AIDecisionRiskGate().validate(proposal(), account(), now=NOW)
    assert result.decision == "BUY"
    assert result.accepted is True
    assert result.execution_authorized is True
    assert result.entry_price == 1.1000
    assert result.stop_loss == 1.0990
    assert result.take_profit == 1.1020
    assert result.estimated_risk_percent == pytest.approx(0.1)


def test_wait_never_authorizes_execution():
    result = AIDecisionRiskGate().validate(
        proposal(decision="WAIT", entry_price=None, stop_loss=None, take_profit=None),
        account(),
        now=NOW,
    )
    assert result.decision == "WAIT"
    assert result.accepted is True
    assert result.execution_authorized is False


@pytest.mark.parametrize(
    "changes, expected",
    [
        ({"daily_losses": 2}, "Daily loss"),
        ({"daily_entries": 3}, "Daily trade"),
        ({"daily_equity_change_percent": -3.0}, "equity-loss"),
        ({"daily_equity_change_percent": 4.0}, "profit-protection"),
        ({"open_positions": 1}, "open-position"),
        ({"observed_at": NOW - timedelta(seconds=31)}, "stale"),
    ],
)
def test_account_protection_blocks_proposal(changes, expected):
    result = AIDecisionRiskGate().validate(proposal(), account(**changes), now=NOW)
    assert result.decision == "WAIT"
    assert result.accepted is False
    assert result.execution_authorized is False
    assert expected.lower() in result.reason.lower()


def test_account_type_does_not_block_ai_risk_validation():
    result = AIDecisionRiskGate().validate(proposal(), account(demo_account_verified=False), now=NOW)
    assert result.accepted is True
    assert result.decision == "BUY"


def test_stale_ai_analysis_is_rejected():
    result = AIDecisionRiskGate().validate(
        proposal(observed_at=NOW - timedelta(seconds=121)), account(), now=NOW
    )
    assert result.decision == "WAIT"
    assert "stale" in result.reason.lower()


def test_wrong_symbol_is_rejected():
    result = AIDecisionRiskGate().validate(
        proposal(symbol="GBPUSD"), account(), now=NOW
    )
    assert result.decision == "WAIT"
    assert "EUR/USD" in result.reason


@pytest.mark.parametrize(
    "decision, entry, stop, target",
    [
        ("BUY", 1.1000, 1.1010, 1.1020),
        ("BUY", 1.1000, 1.0990, 1.0980),
        ("SELL", 1.1000, 1.0990, 1.0980),
        ("SELL", 1.1000, 1.1010, 1.1020),
    ],
)
def test_invalid_directional_price_order_is_rejected(decision, entry, stop, target):
    result = AIDecisionRiskGate().validate(
        proposal(decision=decision, entry_price=entry, stop_loss=stop, take_profit=target),
        account(),
        now=NOW,
    )
    assert result.decision == "WAIT"
    assert "prices must satisfy" in result.reason


def test_selected_lot_above_one_percent_risk_is_rejected():
    result = AIDecisionRiskGate().validate(
        proposal(stop_loss=1.0980),
        account(selected_lot=1.0),
        now=NOW,
    )
    assert result.decision == "WAIT"
    assert "risks" in result.reason


def test_invalid_broker_volume_step_is_rejected():
    result = AIDecisionRiskGate().validate(
        proposal(), account(selected_lot=0.015), now=NOW
    )
    assert result.decision == "WAIT"
    assert "volume step" in result.reason


def test_missing_or_naive_timestamps_fail_closed():
    result = AIDecisionRiskGate().validate(
        proposal(observed_at=datetime(2026, 12, 29, 12, 0)),
        account(),
        now=NOW,
    )
    assert result.decision == "WAIT"
    assert "timezone" in result.reason


def test_risk_gate_never_claims_broker_execution():
    result = AIDecisionRiskGate().validate(proposal(), account(), now=NOW)
    assert "broker preflight and execution confirmation are still required" in result.reason
