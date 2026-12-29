from pathlib import Path

HTML = (Path(__file__).parents[1] / "app/src/main/assets/index.html").read_text(encoding="utf-8")


def test_dashboard_uses_one_start_stop_session_control():
    assert HTML.count('id="sessionButton"') == 1
    assert 'id="connectButton"' not in HTML
    assert 'id="autoButton"' not in HTML
    assert "call('startSession')" in HTML
    assert "call('stopSession')" in HTML
    assert 'id="settingsToggle"' in HTML
    assert 'id="overlayButton"' in HTML


def test_dashboard_does_not_claim_ai_is_ready_from_screen_capture_alone():
    assert "AI READY" not in HTML
    assert "data.visionReady?'AI READY'" not in HTML
