from pathlib import Path

HTML = (Path(__file__).parents[1] / "app/src/main/assets/index.html").read_text(encoding="utf-8")


def test_dashboard_uses_one_start_stop_session_control():
    assert 'id="sessionButton"' in HTML
    assert 'id="connectButton"' not in HTML
    assert 'id="autoButton"' not in HTML
    assert 'nativeCall(\'startSession\')' in HTML
    assert 'nativeCall(\'stopSession\')' in HTML
    assert '.trade-row,.strength-panel,.bottom-grid{display:none!important}' in HTML
    assert 'aria-label="Autonomous session control"' in HTML


def test_dashboard_does_not_claim_ai_is_ready_from_screen_capture_alone():
    assert "CAPTURE ACTIVE · AI NOT CONNECTED" in HTML
    assert "data.visionReady?'AI READY'" in HTML
