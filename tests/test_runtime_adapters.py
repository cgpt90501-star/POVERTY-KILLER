from datetime import datetime, timedelta, timezone

from engine.ai.ai_trading_engine import AIResult, AIDecision
from engine.manual.manual_order_engine import ManualBrokerContext, ManualSide
from engine.runtime.ai_report_adapter import to_dashboard_report
from engine.runtime.manual_request_adapter import ManualRequestAdapter
from engine.runtime.robot_cycle_runner import RobotCycleInput, RobotCycleRunner
from tests.test_robot_trading_engine import valid_snapshot


def broker_context():
    now = datetime.now(timezone.utc)
    return ManualBrokerContext(
        "DEMO", True, True, 1.08000, 1.08012, now, 10, 5, 0.0001,
        0.01, 10.0, 0.01, 10.0, 1000.0, 1000.0, 10.0,
        daily_entries=0, daily_losses=0, daily_equity_change_percent=0.0,
        open_positions=0,
    )


def test_manual_adapter_prepares_but_does_not_submit():
    result = ManualRequestAdapter().prepare({
        "requestId": "ui-request-1", "side": "BUY", "lot": 0.01,
        "stopLoss": 1.0790, "takeProfit": 1.0830,
        "symbol": "EUR/USD", "referencePrice": 1.08012,
    }, broker_context())
    assert result.accepted
    assert result.plan is not None
    assert result.plan.side is ManualSide.BUY
    assert result.plan.volume_lots == 0.01
    assert "submission is still required" in result.reason


def test_manual_adapter_fails_closed_without_trusted_context():
    result = ManualRequestAdapter().prepare({"requestId": "x"}, None)
    assert not result.accepted
    assert result.plan is None


def test_manual_adapter_requires_request_id_for_idempotency():
    result = ManualRequestAdapter().prepare({
        "side": "BUY", "lot": 0.01, "stopLoss": 1.079,
        "takeProfit": 1.083, "symbol": "EURUSD", "referencePrice": 1.08012,
    }, broker_context())
    assert not result.accepted
    assert "requestId" in result.reason


def test_robot_runner_waits_without_provider():
    result = RobotCycleRunner(None).run_once()
    assert result.status == "WAIT"
    assert result.candidate.side.value == "WAIT"


def test_robot_runner_evaluates_once_per_completed_candle():
    now = datetime.now(timezone.utc)
    cycle = RobotCycleInput(valid_snapshot(), "m15-candle-1", now)
    runner = RobotCycleRunner(lambda: cycle)
    first = runner.run_once(now=now)
    second = runner.run_once(now=now)
    assert first.status == "EVALUATED"
    assert first.candidate.side.value == "BUY"
    assert second.status == "DUPLICATE"
    assert second.candidate.side.value == "WAIT"


def test_robot_runner_rejects_stale_snapshot():
    now = datetime.now(timezone.utc)
    cycle = RobotCycleInput(valid_snapshot(), "old-candle", now - timedelta(hours=1))
    result = RobotCycleRunner(lambda: cycle).run_once(now=now)
    assert result.status == "WAIT"
    assert result.candidate.side.value == "WAIT"


def test_ai_report_adapter_marks_decision_as_non_executable():
    result = AIResult(
        AIDecision.BUY, 0.8, "Evidence supports a possible setup.",
        "Invalid below support.", "m15-1", 1.08, 1.078, 1.084, 0.01, "strong",
    )
    report = to_dashboard_report(result, analysed_at=datetime(2026, 12, 27, tzinfo=timezone.utc))
    assert report["decision"] == "BUY"
    assert report["executionAuthorized"] is False
    assert report["sourceCandleId"] == "m15-1"


def test_ai_report_adapter_rejects_naive_timestamp():
    result = AIResult(AIDecision.WAIT, 0.0, "No setup.", "Wait.", "m15-2")
    try:
        to_dashboard_report(result, analysed_at=datetime(2026, 12, 27))
    except ValueError:
        return
    raise AssertionError("Naive timestamp should be rejected.")
