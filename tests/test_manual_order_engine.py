from datetime import datetime, timezone
import unittest

from engine.manual.manual_order_engine import (
    ManualBrokerContext, ManualOrderEngine, ManualOrderRequest, ManualSide,
)


def fixture(side=ManualSide.BUY, lot=0.01, sl=1.0790, tp=1.0830):
    now = datetime.now(timezone.utc)
    entry = 1.08012 if side is ManualSide.BUY else 1.08000
    request = ManualOrderRequest(
        "manual-test-001", "EURUSD", side, lot, sl, tp, entry, now
    )
    broker = ManualBrokerContext(
        "DEMO", True, True, 1.08000, 1.08012, now, 10, 5, 0.0001,
        0.01, 10.0, 0.01, 10.0, 1000.0, 1000.0, 10.0,
        daily_entries=0, daily_losses=0, daily_equity_change_percent=0.0,
        open_positions=0,
    )
    return request, broker


class ManualOrderEngineTests(unittest.TestCase):
    def setUp(self):
        self.engine = ManualOrderEngine()

    def test_valid_buy_uses_exact_user_lot(self):
        req, broker = fixture()
        plan = self.engine.prepare(req, broker)
        self.assertTrue(plan.accepted, plan.reason)
        self.assertEqual(plan.volume_lots, req.user_selected_lot)
        self.assertEqual(plan.side, ManualSide.BUY)

    def test_valid_sell_direction(self):
        req, broker = fixture(ManualSide.SELL, sl=1.0810, tp=1.0780)
        plan = self.engine.prepare(req, broker)
        self.assertTrue(plan.accepted, plan.reason)

    def test_live_account_is_blocked(self):
        req, broker = fixture()
        plan = self.engine.prepare(req, ManualBrokerContext(**{
            **broker.__dict__, "environment": "LIVE"
        }))
        self.assertFalse(plan.accepted)
        self.assertIn("DEMO", plan.reason)

    def test_invalid_buy_stop_direction_is_blocked(self):
        req, broker = fixture(sl=1.0810)
        plan = self.engine.prepare(req, broker)
        self.assertFalse(plan.accepted)

    def test_lot_over_risk_limit_is_blocked_without_resizing(self):
        req, broker = fixture(lot=0.10, sl=1.0780)
        plan = self.engine.prepare(req, broker)
        self.assertFalse(plan.accepted)
        self.assertEqual(plan.volume_lots, 0.0)

    def test_broker_volume_step_is_enforced(self):
        req, broker = fixture(lot=0.015)
        plan = self.engine.prepare(req, broker)
        self.assertFalse(plan.accepted)
        self.assertIn("volume step", plan.reason)

    def test_stale_quote_is_blocked(self):
        req, broker = fixture()
        old = datetime.fromtimestamp(1, timezone.utc)
        plan = self.engine.prepare(req, ManualBrokerContext(**{
            **broker.__dict__, "quote_observed_at": old
        }))
        self.assertFalse(plan.accepted)
        self.assertIn("stale", plan.reason)

    def test_price_moved_more_than_two_pips_is_blocked(self):
        req, broker = fixture()
        req = ManualOrderRequest(**{**req.__dict__, "reference_price": 1.0810})
        plan = self.engine.prepare(req, broker)
        self.assertFalse(plan.accepted)
        self.assertIn("Price moved", plan.reason)

    def test_duplicate_identity_has_stable_idempotency_key(self):
        req, broker = fixture()
        first = self.engine.prepare(req, broker)
        second = self.engine.prepare(req, broker)
        self.assertEqual(first.idempotency_key, second.idempotency_key)
        self.assertTrue(first.idempotency_key)

    def test_unverified_account_is_blocked(self):
        req, broker = fixture()
        plan = self.engine.prepare(req, ManualBrokerContext(**{
            **broker.__dict__, "account_verified": False
        }))
        self.assertFalse(plan.accepted)


if __name__ == "__main__":
    unittest.main()
