"""POVERTY KILLER deterministic EUR/USD Robot strategy.

Pure decision logic over one prepared, completed-candle snapshot. This module
never polls cTrader, downloads candles, calls an AI provider, or submits orders.
The shared server-side execution service must independently re-check all risk,
broker constraints, DEMO identity, and idempotency before execution.

The account owner chooses the lot in the dashboard. The engine never silently
changes that lot or calculates a replacement size. It rejects the chosen lot
if broker bounds/step are invalid or if its estimated stop-loss exposure would
exceed the configured 1% equity risk ceiling.
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from math import isfinite


class Side(str, Enum):
    BUY = "BUY"
    SELL = "SELL"
    WAIT = "WAIT"


@dataclass(frozen=True)
class RobotRules:
    symbol: str = "EURUSD"
    entry_timeframe: str = "M15"
    confirmation_timeframes: tuple[str, str] = ("H1", "H4")
    structure_lookback_candles: int = 5
    london_session_eat: tuple[str, str] = ("10:00", "13:00")
    new_york_session_eat: tuple[str, str] = ("15:30", "19:00")
    ema_fast: int = 50
    ema_slow: int = 200
    rsi_period: int = 14
    atr_period: int = 14
    minimum_breakout_pips: float = 2.0
    breakout_spread_multiple: float = 1.5
    breakout_atr_fraction: float = 0.15
    buy_rsi_min: float = 40.0
    buy_rsi_max: float = 70.0
    sell_rsi_min: float = 30.0
    sell_rsi_max: float = 60.0
    preferred_buy_rsi: tuple[float, float] = (45.0, 65.0)
    preferred_sell_rsi: tuple[float, float] = (35.0, 55.0)
    max_distance_from_ema50_pips: float = 60.0
    max_ema_distance_atr_multiple: float = 1.5
    stop_min_pips: float = 12.0
    stop_max_pips: float = 18.0
    first_target_r: float = 2.0
    second_target_r: float = 4.0
    first_scale_out_fraction: float = 0.50
    risk_per_trade_percent: float = 1.0
    max_daily_losses: int = 2
    max_daily_entries: int = 3
    daily_loss_stop_percent: float = 3.0
    daily_profit_protection_percent: float = 4.0
    max_open_positions: int = 1
    news_blackout_minutes: int = 30
    no_martingale: bool = True


@dataclass(frozen=True)
class RobotSnapshot:
    symbol: str
    data_fresh: bool
    demo_account_verified: bool
    session_allowed: bool
    high_impact_news_clear: bool
    spread_allowed: bool
    volatility_allowed: bool
    h1_trend: str
    h4_trend: str
    price_above_ema50_h1: bool
    price_above_ema200_h1: bool
    price_above_ema50_h4: bool
    price_above_ema200_h4: bool
    h1_structure_break: str
    breakout_distance_pips: float
    retest_hold_count: int
    m15_candle_closed: bool
    stop_beyond_retest_extreme: bool
    m15_confirmation: str
    rsi14: float
    atr14_pips: float
    distance_from_ema50_pips: float
    stop_distance_pips: float
    support_resistance_room_r: float
    spread_pips: float
    daily_losses: int
    daily_entries: int
    daily_equity_change_percent: float
    open_positions: int
    # Lot is chosen by the user in the dashboard; it is never auto-sized.
    user_selected_lot: float
    broker_min_lot: float
    broker_max_lot: float
    broker_lot_step: float
    pip_value_per_lot: float
    equity: float


@dataclass(frozen=True)
class TradeCandidate:
    side: Side
    reason: str
    user_selected_lot: float
    estimated_stop_risk_percent: float
    stop_distance_pips: float
    first_target_r: float
    final_target_r: float
    scale_out_fraction: float
    risk_limit_percent: float


def _finite(value: float) -> bool:
    try:
        return isfinite(float(value))
    except (TypeError, ValueError):
        return False


def _wait(reason: str) -> TradeCandidate:
    return TradeCandidate(Side.WAIT, reason, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)


class RobotTradingEngine:
    def __init__(self, rules: RobotRules = RobotRules()) -> None:
        self.rules = rules

    def evaluate(self, s: RobotSnapshot) -> TradeCandidate:
        r = self.rules
        if s.symbol != r.symbol:
            return _wait("Only EUR/USD is enabled.")
        if not s.data_fresh or not s.demo_account_verified:
            return _wait("Fresh market data and verified DEMO account identity are required.")
        if not s.session_allowed or not s.high_impact_news_clear:
            return _wait("Outside the approved session or inside the major-news blackout.")
        if not s.spread_allowed or not s.volatility_allowed:
            return _wait("Spread or volatility protection rejected this setup.")
        if s.daily_losses >= r.max_daily_losses or s.daily_entries >= r.max_daily_entries:
            return _wait("Daily loss or entry limit reached.")
        if not _finite(s.daily_equity_change_percent):
            return _wait("Daily equity result is missing.")
        if s.daily_equity_change_percent <= -r.daily_loss_stop_percent:
            return _wait("Daily equity-loss protection reached.")
        if s.daily_equity_change_percent >= r.daily_profit_protection_percent:
            return _wait("Daily profit-protection target reached.")
        if s.open_positions >= r.max_open_positions:
            return _wait("Maximum open-position limit reached.")
        if not s.m15_candle_closed:
            return _wait("Wait for the M15 confirmation candle to close.")

        numeric = (
            s.breakout_distance_pips, s.rsi14, s.atr14_pips,
            s.distance_from_ema50_pips, s.stop_distance_pips,
            s.support_resistance_room_r, s.spread_pips,
            s.user_selected_lot, s.broker_min_lot, s.broker_max_lot,
            s.broker_lot_step, s.pip_value_per_lot, s.equity,
        )
        if not all(_finite(v) for v in numeric):
            return _wait("Required market, broker or lot information is missing.")
        if s.atr14_pips <= 0 or s.spread_pips < 0 or s.equity <= 0:
            return _wait("ATR, spread or account equity is invalid.")
        if s.pip_value_per_lot <= 0 or s.broker_lot_step <= 0:
            return _wait("Broker pip value or volume step is invalid.")
        if s.broker_min_lot <= 0 or s.broker_max_lot < s.broker_min_lot:
            return _wait("Broker lot limits are invalid.")
        if not (s.broker_min_lot <= s.user_selected_lot <= s.broker_max_lot):
            return _wait("The lot selected in the dashboard is outside broker limits.")
        step_units = (s.user_selected_lot - s.broker_min_lot) / s.broker_lot_step
        if abs(step_units - round(step_units)) > 1e-6:
            return _wait("The selected lot does not match the broker's volume step.")

        # Keep the chosen lot, but reject it if its stop-loss exposure exceeds 1%.
        if not (r.stop_min_pips <= s.stop_distance_pips <= r.stop_max_pips):
            return _wait("A valid structural Stop Loss must be between 12 and 18 pips.")
        estimated_risk = (
            s.user_selected_lot * s.pip_value_per_lot * s.stop_distance_pips
            / s.equity * 100.0
        )
        if estimated_risk > r.risk_per_trade_percent + 1e-9:
            return _wait(
                f"Your selected lot risks approximately {estimated_risk:.2f}% at this Stop Loss; "
                f"the limit is {r.risk_per_trade_percent:.2f}%. Choose a smaller lot."
            )

        # Adaptive breakout threshold avoids both tiny noise breaks and a rigid 5-pip rule.
        breakout_floor = max(
            r.minimum_breakout_pips,
            s.spread_pips * r.breakout_spread_multiple,
            s.atr14_pips * r.breakout_atr_fraction,
        )
        if s.breakout_distance_pips < breakout_floor:
            return _wait("The structure break is not sufficiently clear relative to spread and ATR.")
        if s.retest_hold_count < 1:
            return _wait("A retest of the broken H1 level has not been confirmed.")
        if not s.stop_beyond_retest_extreme:
            return _wait("Stop Loss must sit beyond the retest swing extreme.")

        # Avoid chasing an extended move; ATR adapts the distance cap to volatility.
        extension_limit = min(
            r.max_distance_from_ema50_pips,
            max(12.0, s.atr14_pips * r.max_ema_distance_atr_multiple),
        )
        if s.distance_from_ema50_pips > extension_limit:
            return _wait("Price is extended from EMA50; do not chase the move.")

        if not (0.0 <= s.rsi14 <= 100.0):
            return _wait("RSI reading is invalid.")

        h1 = s.h1_trend.upper()
        h4 = s.h4_trend.upper()
        confirmation = s.m15_confirmation.upper()
        buy_h1 = h1 == "BULLISH" and s.price_above_ema50_h1 and s.price_above_ema200_h1
        sell_h1 = h1 == "BEARISH" and not s.price_above_ema50_h1 and not s.price_above_ema200_h1
        # H4 may be aligned or neutral; a clearly opposing H4 trend blocks the entry.
        buy_h4_ok = h4 in {"BULLISH", "NEUTRAL"}
        sell_h4_ok = h4 in {"BEARISH", "NEUTRAL"}

        buy_patterns = {"BULLISH_ENGULFING", "BULLISH_PIN_BAR", "BULLISH_STRONG_CLOSE"}
        sell_patterns = {"BEARISH_ENGULFING", "BEARISH_PIN_BAR", "BEARISH_STRONG_CLOSE"}
        buy = (
            buy_h1 and buy_h4_ok and s.h1_structure_break.upper() == "RESISTANCE"
            and confirmation in buy_patterns and r.buy_rsi_min <= s.rsi14 <= r.buy_rsi_max
        )
        sell = (
            sell_h1 and sell_h4_ok and s.h1_structure_break.upper() == "SUPPORT"
            and confirmation in sell_patterns and r.sell_rsi_min <= s.rsi14 <= r.sell_rsi_max
        )
        if buy:
            return self._candidate(Side.BUY, s, "H1 bullish trend; H4 aligned/neutral; H1 resistance break and M15 retest confirmation.")
        if sell:
            return self._candidate(Side.SELL, s, "H1 bearish trend; H4 aligned/neutral; H1 support break and M15 retest confirmation.")
        return _wait("No complete breakout-and-retest setup. Wait for the next completed M15 candle.")

    def _candidate(self, side: Side, s: RobotSnapshot, reason: str) -> TradeCandidate:
        r = self.rules
        if s.support_resistance_room_r < r.first_target_r:
            return _wait("Insufficient room to the next H1 structure for the first 2R target.")
        final_target_r = min(r.second_target_r, s.support_resistance_room_r)
        risk_percent = (
            s.user_selected_lot * s.pip_value_per_lot * s.stop_distance_pips
            / s.equity * 100.0
        )
        return TradeCandidate(
            side=side,
            reason=reason,
            user_selected_lot=s.user_selected_lot,
            estimated_stop_risk_percent=risk_percent,
            stop_distance_pips=s.stop_distance_pips,
            first_target_r=r.first_target_r,
            final_target_r=final_target_r,
            scale_out_fraction=r.first_scale_out_fraction,
            risk_limit_percent=r.risk_per_trade_percent,
        )
