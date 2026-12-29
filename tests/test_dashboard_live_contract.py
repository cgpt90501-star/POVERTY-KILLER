"""Regression checks for the code-built BOT B Android dashboard."""
from pathlib import Path
import re


def dashboard():
    return Path("dashboard-code/index.html").read_text(encoding="utf-8")


def test_android_and_web_dashboards_stay_identical():
    android = Path("app/src/main/assets/index.html").read_text(encoding="utf-8")
    assert android == dashboard()


def test_dashboard_is_built_from_code_not_a_flat_reference_image():
    html = dashboard()
    assert '<img class="art"' not in html
    assert 'src="bot-b-original.jpg"' not in html
    assert ".app-shell" in html
    assert 'class="brand-mark"' in html
    assert 'class="risk-card"' in html
    assert 'class="ai-core"' in html
    assert 'class="strength-panel"' in html
    assert 'class="market-card"' in html


def test_eurusd_only_and_m15_default():
    html = dashboard()
    assert 'id="marketSymbol">EUR/USD</strong>' in html
    assert 'id="timeframe">M15</strong>' in html
    assert "XAUUSD" not in html
    assert "XAUUSD GOLD" not in html
    assert "FOREX GOLD" not in html


def test_risk_controls_are_grouped_and_blank_initially():
    html = dashboard()
    assert html.count('id="slInput"') == 1
    assert html.count('id="tpInput"') == 1
    assert html.count('id="setRisk"') == 1
    assert 'placeholder="SL  --"' in html
    assert 'placeholder="TP  --"' in html
    assert "Enter Stop Loss and Take Profit first." in html


def test_indicators_and_market_values_start_empty():
    html = dashboard()
    for element_id in ["rsiValue", "maWhite", "maYellow", "price", "session", "trend"]:
        assert f'id="{element_id}">--' in html
    assert 'id="rsiState">--' in html
    assert 'id="buyStrength">--%' in html
    assert 'id="sellStrength">--%' in html
    assert 'id="lotValue">--</div>' in html


def test_single_start_stop_control_is_a_real_native_action():
    html = dashboard()
    assert 'id="sessionButton"' in html
    assert 'aria-label="Autonomous session control"' in html
    assert "START" in html
    assert "STOP" in html
    assert 'id="connectButton"' not in html
    assert 'id="autoButton"' not in html
    assert "getRuntimeStatus" in html
    assert "startSession" in html
    assert "stopSession" in html
    assert "pk:runtime-status" in html
    assert ".trade-row,.strength-panel,.bottom-grid{display:none!important}" in html


def test_manual_order_controls_fail_closed():
    html = dashboard()
    assert 'id="buyOrder"' in html
    assert 'id="sellOrder"' in html
    assert "prepareManualRequest" in html
    assert "Not Connected. Connect the required systems first." in html


def test_lot_controls_work_but_start_empty():
    html = dashboard()
    assert 'id="lotMinus"' in html
    assert 'id="lotPlus"' in html
    assert "state.lot===null?0.01" in html
    assert "Use + to set the first value." in html
    assert "Math.min(10" in html
    assert "Math.max(0.01" in html


def test_no_unnecessary_background_image_or_external_artwork():
    html = dashboard()
    assert "<img" not in html
    assert "background-image:url(" not in html
    assert "bot-b-original.jpg" not in html
