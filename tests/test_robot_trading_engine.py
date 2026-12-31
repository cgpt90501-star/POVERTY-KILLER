import unittest
from dataclasses import replace

from engine.robot.robot_trading_engine import RobotSnapshot, RobotTradingEngine, Side


def valid_snapshot(**changes):
    base = RobotSnapshot(
        symbol="EURUSD", data_fresh=True, demo_account_verified=True,
        session_allowed=True, high_impact_news_clear=True,
        spread_allowed=True, volatility_allowed=True,
        h1_trend="BULLISH", h4_trend="NEUTRAL",
        price_above_ema50_h1=True, price_above_ema200_h1=True,
        price_above_ema50_h4=True, price_above_ema200_h4=True,
        h1_structure_break="RESISTANCE", breakout_distance_pips=4.0,
        retest_hold_count=1, m15_candle_closed=True,
        stop_beyond_retest_extreme=True, m15_confirmation="BULLISH_ENGULFING",
        rsi14=68.0, atr14_pips=10.0, distance_from_ema50_pips=8.0,
        stop_distance_pips=15.0, support_resistance_room_r=4.0,
        spread_pips=1.0, daily_losses=0, daily_entries=0,
        daily_equity_change_percent=0.0, open_positions=0,
        user_selected_lot=0.01, broker_min_lot=0.01,
        broker_max_lot=10.0, broker_lot_step=0.01,
        pip_value_per_lot=10.0, equity=1000.0,
    )
    return replace(base, **changes)


class RobotStrategyTests(unittest.TestCase):
    def setUp(self):
        self.engine = RobotTradingEngine()

    def test_valid_buy_allows_neutral_h4_and_one_retest_candle(self):
        result = self.engine.evaluate(valid_snapshot())
        self.assertEqual(result.side, Side.BUY)
        self.assertEqual(result.user_selected_lot, 0.01)

    def test_user_lot_is_not_auto_changed(self):
        result = self.engine.evaluate(valid_snapshot(user_selected_lot=0.02))
        self.assertEqual(result.side, Side.BUY)
        self.assertEqual(result.user_selected_lot, 0.02)

    def test_rejects_lot_that_exceeds_one_percent_risk(self):
        result = self.engine.evaluate(valid_snapshot(user_selected_lot=0.10))
        self.assertEqual(result.side, Side.WAIT)
        self.assertIn("smaller lot", result.reason)

    def test_rejects_lot_outside_broker_limits(self):
        result = self.engine.evaluate(valid_snapshot(user_selected_lot=20.0))
        self.assertEqual(result.side, Side.WAIT)

    def test_rejects_same_direction_setup_when_h4_strongly_opposes(self):
        result = self.engine.evaluate(valid_snapshot(h4_trend="BEARISH"))
        self.assertEqual(result.side, Side.WAIT)

    def test_rejects_unclosed_m15_candle(self):
        result = self.engine.evaluate(valid_snapshot(m15_candle_closed=False))
        self.assertEqual(result.side, Side.WAIT)

    def test_rejects_missing_retest(self):
        result = self.engine.evaluate(valid_snapshot(retest_hold_count=0))
        self.assertEqual(result.side, Side.WAIT)

    def test_rsi_flexibility_accepts_upper_buy_range(self):
        result = self.engine.evaluate(valid_snapshot(rsi14=69.0))
        self.assertEqual(result.side, Side.BUY)

    def test_rejects_overextended_entry(self):
        result = self.engine.evaluate(valid_snapshot(distance_from_ema50_pips=30.0))
        self.assertEqual(result.side, Side.WAIT)

    def test_account_type_does_not_block_robot_signal(self):
        result = self.engine.evaluate(valid_snapshot(demo_account_verified=False))
        self.assertEqual(result.side, Side.BUY)


if __name__ == "__main__":
    unittest.main()
