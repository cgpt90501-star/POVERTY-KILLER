"""Regression checks for the clean dashboard-only BOT B stage."""
from pathlib import Path
import re


def test_android_and_web_dashboards_stay_identical():
    android = Path("app/src/main/assets/index.html").read_text(encoding="utf-8")
    web = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert android == web


def test_eurusd_only_and_no_gold_symbol():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert "FOREX - EUR/USD" in html
    assert "MARKET DATA SYMBOL: EUR/USD" in html
    assert "XAUUSD" not in html
    assert "XAUUSD GOLD" not in html
    assert "FOREX GOLD" not in html
    assert "GOLD" not in html


def test_risk_controls_are_one_stacked_container():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert html.count('id="slInput"') == 1
    assert html.count('id="tpInput"') == 1
    assert html.count('id="setRisk"') == 1
    panel = re.search(r'<section class="riskPanel".*?</section>', html, re.S).group(0)
    assert panel.index("STOP LOSS") < panel.index('id="slInput"')
    assert panel.index("TAKE PROFIT") < panel.index('id="tpInput"')
    assert panel.index('id="tpInput"') < panel.index('id="setRisk"')
    assert "flex-direction:column" in html
    assert "position:static" in html


def test_strength_is_rebuilt_without_old_scale_or_duplicate_labels():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert html.count('id="buyStrength"') == 1
    assert html.count('id="sellStrength"') == 1
    assert "Buy Strength --%" in html
    assert "Sell Strength --%" in html
    assert "Over Sell" not in html
    assert "strengthMask" not in html


def test_only_one_disconnected_status_and_no_live_dot():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert html.count("NOT CONNECTED") == 1
    assert "LIVE" not in html
    assert 'id="aiCaption"' in html


def test_dashboard_stage_controls_and_blank_values_are_preserved():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert 'id="connectButton"' in html
    assert "Connection not built yet - dashboard stage." in html
    assert "Not Connected" in html
    assert 'id="timeframe">M15</div>' in html
    assert 'id="lotValue">0.01</div>' in html
    assert 'placeholder="--"' in html
    assert "let lot=0.01" in html
    assert "Math.round((lot+0.01)*100)/100" in html
    assert "Math.round((lot-0.01)*100)/100" in html
    assert "SAVED  Lot:" in html
