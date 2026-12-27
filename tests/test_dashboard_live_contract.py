"""Regression checks for the dashboard-only BOT B stage."""
from pathlib import Path


def test_android_and_web_dashboards_stay_identical():
    android = Path("app/src/main/assets/index.html").read_text(encoding="utf-8")
    web = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert android == web


def test_original_artwork_and_requested_instrument_are_preserved():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert '<img class="art" src="bot-b-original.jpg"' in html
    assert 'id="instrumentText"' in html
    assert 'FOREX - EUR/USD' in html
    assert 'XAUUSD GOLD' not in html


def test_dashboard_starts_blank_and_ai_is_not_connected():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    for field in ("price", "spread", "rsiValue", "maWhite", "maYellow", "session", "trend"):
        assert f'id="{field}">—</div>' in html or f"$('{field}').textContent='--'" in html
    assert 'id="aiCaption" aria-live="polite">NOT CONNECTED</div>' in html
    assert 'id="timeframe">M15</div>' in html
    assert 'id="buyStrength">—%</div>' in html
    assert 'id="sellStrength">—%</div>' in html
    assert 'id="aiButton"' not in html
    assert "pk:market-update" not in html
    assert "pk:connection-status" not in html


def test_connect_and_order_buttons_are_dashboard_only():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert 'id="connectButton"' in html
    assert "Connection not built yet - dashboard stage." in html
    assert "Not Connected" in html
    assert "$('buyOrder').addEventListener('click'" in html
    assert "$('sellOrder').addEventListener('click'" in html


def test_stop_loss_take_profit_and_set_confirmation_are_local():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert 'id="slInput"' in html and 'id="tpInput"' in html
    assert "e.target.select()" in html
    assert "SAVED  Lot:" in html
    assert "saved={lot:lot.toFixed(2),sl:$('slInput').value.trim(),tp:$('tpInput').value.trim()}" in html


def test_risk_labels_are_above_separate_inputs_and_controls_fit_right_column():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert 'class="riskLabel slLabel">STOP LOSS</div>' in html
    assert 'class="riskLabel tpLabel">TAKE PROFIT</div>' in html
    assert '.slLabel{top:19.1%}.tpLabel{top:25.1%}' in html
    assert '.sl{top:21.7%}.tp{top:27.7%}' in html
    assert '.set{left:56%;top:32.1%;width:37%' in html
    assert 'class="lotGlyph minus"' in html and 'class="lotGlyph plus"' in html
    assert 'class="strengthMask left"' in html and 'class="strengthMask right"' in html


def test_lot_starts_at_001_and_plus_minus_replace_value():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert 'id="lotValue">0.01</div>' in html
    assert "let lot=0.01" in html
    assert "Math.round((lot+0.01)*100)/100" in html
    assert "Math.round((lot-0.01)*100)/100" in html
