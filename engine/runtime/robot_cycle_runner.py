"""Safe, independent scheduler adapter for the existing Robot strategy.

A caller supplies a prepared snapshot from a future shared market-data cache.
This module never fetches data, uses screenshots, calls AI, or submits orders.
Missing, stale, duplicate, or failed inputs produce WAIT.
"""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
from threading import Lock
from typing import Callable

from engine.robot.robot_trading_engine import RobotSnapshot, RobotTradingEngine, Side, TradeCandidate


@dataclass(frozen=True)
class RobotCycleInput:
    snapshot: RobotSnapshot
    completed_m15_candle_id: str
    observed_at: datetime


@dataclass(frozen=True)
class RobotCycleResult:
    status: str
    reason: str
    completed_m15_candle_id: str | None
    candidate: TradeCandidate


def _wait(reason: str) -> TradeCandidate:
    return TradeCandidate(Side.WAIT, reason, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)


class RobotCycleRunner:
    """Runs at most one evaluation per completed M15 candle.

    The provider must read from an independently maintained, validated cache.
    A scheduler tick is not permission to poll a broker or execute an order.
    """

    def __init__(
        self,
        snapshot_provider: Callable[[], RobotCycleInput | None] | None,
        engine: RobotTradingEngine | None = None,
        *,
        max_snapshot_age_seconds: int = 20 * 60,
    ) -> None:
        if max_snapshot_age_seconds < 1:
            raise ValueError("max_snapshot_age_seconds must be positive.")
        self._provider = snapshot_provider
        self._engine = engine or RobotTradingEngine()
        self._max_age = max_snapshot_age_seconds
        self._lock = Lock()
        self._last_candle_id: str | None = None

    def run_once(self, *, now: datetime | None = None) -> RobotCycleResult:
        if not self._lock.acquire(blocking=False):
            reason = "A Robot cycle is already running; overlapping cycle skipped."
            return RobotCycleResult("BUSY", reason, None, _wait(reason))
        try:
            if self._provider is None:
                reason = "Robot market snapshot provider is not configured; waiting for data."
                return RobotCycleResult("WAIT", reason, None, _wait(reason))
            try:
                cycle = self._provider()
            except Exception as exc:
                reason = f"Robot snapshot provider failed ({type(exc).__name__}); trading paused."
                return RobotCycleResult("ERROR", reason, None, _wait(reason))
            if cycle is None:
                reason = "No prepared Robot market snapshot is available; waiting for data."
                return RobotCycleResult("WAIT", reason, None, _wait(reason))
            if not cycle.completed_m15_candle_id or len(cycle.completed_m15_candle_id) > 128:
                reason = "A valid completed M15 candle identifier is required."
                return RobotCycleResult("WAIT", reason, None, _wait(reason))
            if cycle.observed_at.tzinfo is None:
                reason = "Robot snapshot timestamp must include a timezone."
                return RobotCycleResult("WAIT", reason, cycle.completed_m15_candle_id, _wait(reason))
            current = now or datetime.now(timezone.utc)
            if current.tzinfo is None:
                raise ValueError("now must include a timezone.")
            age = (current.astimezone(timezone.utc) - cycle.observed_at.astimezone(timezone.utc)).total_seconds()
            if age < -2 or age > self._max_age or not cycle.snapshot.data_fresh:
                reason = "Robot market snapshot is stale or timestamp-invalid; waiting for fresh data."
                return RobotCycleResult("WAIT", reason, cycle.completed_m15_candle_id, _wait(reason))
            if cycle.completed_m15_candle_id == self._last_candle_id:
                reason = "This completed M15 candle was already evaluated; duplicate cycle skipped."
                return RobotCycleResult("DUPLICATE", reason, cycle.completed_m15_candle_id, _wait(reason))
            # Mark before evaluation so exceptions/retries cannot evaluate this candle repeatedly.
            self._last_candle_id = cycle.completed_m15_candle_id
            try:
                candidate = self._engine.evaluate(cycle.snapshot)
            except Exception as exc:
                reason = f"Robot strategy evaluation failed ({type(exc).__name__}); trading paused."
                return RobotCycleResult("ERROR", reason, cycle.completed_m15_candle_id, _wait(reason))
            return RobotCycleResult("EVALUATED", candidate.reason, cycle.completed_m15_candle_id, candidate)
        finally:
            self._lock.release()
