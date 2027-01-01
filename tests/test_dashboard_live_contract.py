"""Regression checks for the simplified Poverty Killer control screen."""
from pathlib import Path


def dashboard():
    return Path("dashboard-code/index.html").read_text(encoding="utf-8")


def test_android_and_web_dashboards_stay_identical():
    android = Path("app/src/main/assets/index.html").read_text(encoding="utf-8")
    assert android == dashboard()


def test_main_screen_has_only_session_control_and_settings():
    html = dashboard()
    assert 'id="sessionButton"' in html
    assert html.count('id="sessionButton"') == 1
    assert 'id="settingsToggle"' in html
    assert 'id="settingsPanel"' in html
    assert 'id="overlayButton"' in html
    assert 'id="connectButton"' not in html
    assert 'id="autoButton"' not in html
    assert 'id="buyOrder"' not in html
    assert 'id="sellOrder"' not in html
    assert 'class="ai-core"' not in html
    assert 'class="risk-card"' not in html


def test_session_controls_call_the_shared_android_session_bridge():
    html = dashboard()
    assert "getRuntimeStatus" in html
    assert "call('startSession')" in html
    assert "call('stopSession')" in html
    assert "pk:runtime-status" in html


def test_floating_control_has_an_explicit_permission_setting():
    html = dashboard()
    assert "getOverlayStatus" in html
    assert "setOverlayEnabled" in html
    assert "Allow display over other apps" in html
    assert "floating square control" in html


def test_screen_capture_does_not_claim_the_ai_brain_is_ready():
    html = dashboard()
    assert "AI READY" not in html
    assert "autonomous trading is active" not in html


def test_main_screen_supports_user_selected_mt5_symbols_and_accounts():
    html = dashboard()
    assert "ANY MT5 SYMBOL" in html
    assert "USER-SELECTED ACCOUNT" in html
    assert "KEEP MT5 VISIBLE IN SPLIT-SCREEN" in html


def test_dashboard_does_not_run_continuous_status_refresh_polling():
    html = dashboard()
    assert "setInterval(" not in html
    assert "location.reload" not in html
