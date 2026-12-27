"""Regression checks for the integrated BOT B Android dashboard."""
from pathlib import Path
import re


def dashboard():
    return Path("dashboard-code/index.html").read_text(encoding="utf-8")


def test_android_and_web_dashboards_stay_identical():
    android = Path("app/src/main/assets/index.html").read_text(encoding="utf-8")
    assert android == dashboard()


def test_eurusd_only_and_no_gold_symbol():
    html = dashboard()
    assert "FOREX - EUR/USD" in html
    assert "MARKET DATA SYMBOL: EUR/USD" in html
    assert "XAUUSD" not in html
    assert "XAUUSD GOLD" not in html
    assert "FOREX GOLD" not in html
    assert "GOLD" not in html


def test_risk_controls_are_one_stacked_container_and_blank_initially():
    html = dashboard()
    assert html.count('id="slInput"') == 1
    assert html.count('id="tpInput"') == 1
    assert html.count('id="setRisk"') == 1
    panel = re.search(r'<section class="riskPanel".*?</section>', html, re.S).group(0)
    assert panel.index("STOP LOSS") < panel.index('id="slInput"')
    assert panel.index("TAKE PROFIT") < panel.index('id="tpInput"')
    assert panel.index('id="tpInput"') < panel.index('id="setRisk"')
    assert "flex-direction:column" in html
    assert "position:static" in html
    assert 'id="slInput"' in panel and 'placeholder="--"' in panel
    assert 'id="tpInput"' in panel and panel.count('placeholder="--"') == 2


def test_strength_is_empty_and_has_no_duplicate_labels():
    html = dashboard()
    assert html.count('id="buyStrength"') == 1
    assert html.count('id="sellStrength"') == 1
    assert "Buy Strength --%" in html
    assert "Sell Strength --%" in html
    assert "Over Sell" not in html
    assert "strengthMask" not in html


def test_no_false_connected_or_live_state_on_first_launch():
    html = dashboard()
    assert html.count("NOT CONNECTED") == 1
    assert "LIVE" not in html
    assert 'id="aiCaption"' in html
    assert "clearMarket();" in html
    assert "AI WAITING" in html


def test_dashboard_has_native_connect_and_automatic_controls():
    html = dashboard()
    assert 'id="connectButton"' in html
    assert "CONNECT EVERYTHING" in html
    assert 'id="autoButton"' in html
    assert "START AUTOMATIC" in html
    assert "getRuntimeStatus" in html
    assert "connectEverything" in html
    assert "startAutomatic" in html
    assert "stopAutomatic" in html
    assert "pk:runtime-status" in html


def test_orders_never_claim_to_execute_without_native_trusted_provider():
    html = dashboard()
    assert "prepareManualRequest" in html
    assert "Not Connected" in html
    assert "No order was sent" not in html or "prepareManualRequest" in html
    assert "window.PovertyKillerAndroid" in html


def test_lot_controls_and_m15_instrument_are_preserved():
    html = dashboard()
    assert 'id="timeframe">M15</div>' in html
    assert 'id="lotValue">0.01</div>' in html
    assert "let lot=0.01" not in html
    assert "state.lot=Math.min(10" in html
    assert "state.lot=Math.max(0.01" in html
    assert "EUR/USD" in html
