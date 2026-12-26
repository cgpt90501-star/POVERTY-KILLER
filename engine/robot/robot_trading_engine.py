"""POVERTY KILLER deterministic EUR/USD Robot engine.

Pure strategy evaluation over a prepared snapshot. This module never calls the
broker, fetches candles, polls market data, or submits orders. The shared
execution/risk service must independently validate every candidate.

Strategy copied from the user's ISAAC-AI EUR/USD breakout-and-retest rules,
with the additional explicit five-pip breakout and two-candle retest-hold
checks recorded in the earlier strategy specification. Any missing evidence
means WAIT, never a guessed trade.
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from math import isfinite
from typing import Optional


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
    min_breakout_pips: float = 5.0
    retest_hold_candles: int = 2
    buy_rsi_min: float = 45.0
    buy_rsi_max: float = 65.0
    sell_rsi_min: float = 35.0
    sell_rsi_max: float = 55.0
    max_distance_from_ema50_pips: float = 60.0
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
    adx14: float
    distance_from_ema50_pips: float
    stop_distance_pips: float
    support_resistance_room_r: float
    daily_losses: int
    daily_entries: int
    daily_equity_change_percent: float
    open_positions: int
    pip_value_per_lot: float
    equity: float
    available_volume_step: float = 0.01


@dataclass(frozen=True)
class TradeCandidate:
    side: Side
    reason: str
    stop_distance_pips: float
    first_target_r: float
    final_target_r: float
    scale_out_fraction: float
    risk_per_trade_percent: float


def _finite(value: float) -> bool:
    return isfinite(float(value))


class RobotTradingEngine:
    def __init__(self, rules: RobotRules = RobotRules()) -> None:
        self.rules = rules

    def evaluate(self, s: RobotSnapshot) -> TradeCandidate:
        r = self.rules
        if s.symbol != r.symbol:
            return self._wait("Only EUR/USD is enabled.")
        if not s.data_fresh or not s.demo_account_verified:
            return self._wait("Fresh data and verified DEMO identity are required.")
        if not (s.session_allowed and s.high_impact_news_clear):
            return self._wait("Outside approved session or inside the high-impact news blackout.")
        if not (s.spread_allowed and s.volatility_allowed):
            return self._wait("Spread or volatility filter rejected the setup.")
        if s.daily_losses >= r.max_daily_losses or s.daily_entries >= r.max_daily_entries:
            return self._wait("Daily loss or entry limit reached.")
        if s.daily_equity_change_percent <= -r.daily_loss_stop_percent:
            return self._wait("Daily equity-loss protection reached.")
        if s.daily_equity_change_percent >= r.daily_profit_protection_percent:
            return self._wait("Daily profit-protection target reached.")
        if s.open_positions >= r.max_open_positions:
            return self._wait("Maximum open-position limit reached.")
        values = (s.breakout_distance_pips, s.rsi14, s.adx14, s.distance_from_ema50_pips,
                  s.stop_distance_pips, s.support_resistance_room_r, s.pip_value_per_lot,
                  s.equity, s.daily_equity_change_percent)
        if not all(_finite(v) for v in values):
            return self._wait("Required indicator or risk evidence is missing.")
        if s.breakout_distance_pips < r.min_breakout_pips:
            return self._wait("H1 structure breakout is smaller than the required five pips.")
        if s.retest_hold_count < r.retest_hold_candles or not s.m15_candle_closed:
            return self._wait("The M15 retest/confirmation candle is not fully closed and confirmed.")
        if not s.stop_beyond_retest_extreme:
            return self._wait("Stop Loss is not confirmed beyond the retest swing extreme.")
        if s.distance_from_ema50_pips > r.max_distance_from_ema50_pips:
            return self._wait("Price is too extended from EMA50.")
        if not (r.stop_min_pips <= s.stop_distance_pips <= r.stop_max_pips):
            return self._wait("Structural stop distance is outside the 12–18 pip rule.")
        if s.adx14 < 20:
            return self._wait("ADX trend-strength filter is not satisfied.")

        buy_trend = (s.h1_trend.upper() == "BULLISH" and s.h4_trend.upper() == "BULLISH"
                     and s.price_above_ema50_h1 and s.price_above_ema200_h1
                     and s.price_above_ema50_h4 and s.price_above_ema200_h4)
        sell_trend = (s.h1_trend.upper() == "BEARISH" and s.h4_trend.upper() == "BEARISH"
                      and not s.price_above_ema50_h1 and not s.price_above_ema200_h1
                      and not s.price_above_ema50_h4 and not s.price_above_ema200_h4)

        if (buy_trend and s.h1_structure_break.upper() == "RESISTANCE"
                and s.m15_confirmation.upper() in {"BULLISH_ENGULFING", "BULLISH_PIN_BAR"}
                and r.buy_rsi_min <= s.rsi14 <= r.buy_rsi_max):
            return self._candidate(Side.BUY, s, "H1/H4 bullish alignment, H1 resistance breakout, two-candle M15 retest hold, bullish candle and RSI confirmation.")
        if (sell_trend and s.h1_structure_break.upper() == "SUPPORT"
                and s.m15_confirmation.upper() in {"BEARISH_ENGULFING", "BEARISH_PIN_BAR"}
                and r.sell_rsi_min <= s.rsi14 <= r.sell_rsi_max):
            return self._candidate(Side.SELL, s, "H1/H4 bearish alignment, H1 support breakdown, two-candle M15 retest hold, bearish candle and RSI confirmation.")
        return self._wait("No complete breakout-and-retest setup. Wait for a new completed M15 candle.")

    def _candidate(self, side: Side, s: RobotSnapshot, reason: str) -> TradeCandidate:
        r = self.rules
        if s.support_resistance_room_r < r.first_target_r:
            return self._wait("Insufficient room to the next H1 structure for minimum reward/risk.")
        final_target_r = min(r.second_target_r, s.support_resistance_room_r)
        return TradeCandidate(side, reason, s.stop_distance_pips, r.first_target_r,
                              final_target_r, r.first_scale_out_fraction,
                              r.risk_per_trade_percent)

    @staticmethod
    def _wait(reason: str) -> TradeCandidate:
        return TradeCandidate(Side.WAIT, reason, 0.0, 0.0, 0.0, 0.0, 0.0)
