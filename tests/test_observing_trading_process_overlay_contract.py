from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OVERLAY = ROOT / "android-integration/src/main/java/com/povertykiller/runtime/ObservingTradingProcessOverlay.kt"
CONTROL = ROOT / "android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt"


def test_observing_overlay_is_owner_started_and_stopped_from_floating_menu():
    source = CONTROL.read_text(encoding="utf-8")
    assert 'OBSERVING TRADING PROCESS · START' in source
    assert 'ObservingTradingProcessOverlay.toggle(applicationContext)' in source
    assert 'ObservingTradingProcessOverlay.restoreIfRequested(applicationContext)' in source


def test_observing_overlay_display_is_touch_through_except_small_controls():
    source = OVERLAY.read_text(encoding="utf-8")
    assert "FLAG_NOT_TOUCHABLE" in source
    assert "DragTouch" in source
    assert "ResizeTouch" in source
    assert 'makeControl("STOP"' in source
    assert "wm.addView(it, dragParams)" in source
    assert "wm.addView(it, stopParams)" in source
    assert "wm.addView(it, resizeParams)" in source


def test_observing_overlay_saves_geometry_and_restores_owner_enabled_state():
    source = OVERLAY.read_text(encoding="utf-8")
    assert 'KEY_ENABLED = "observing_process_overlay_enabled"' in source
    assert 'KEY_WIDTH = "observing_process_overlay_width"' in source
    assert 'KEY_HEIGHT = "observing_process_overlay_height"' in source
    assert "saveGeometry()" in source
    assert "restoreIfRequested" in source


def test_stage_a_overlay_is_display_only_and_does_not_touch_capture_or_orders():
    source = OVERLAY.read_text(encoding="utf-8")
    assert "No capture, recording, Gemini, journal, or trading APIs are invoked here." in source
    assert "No candles or patterns are invented." in source
    assert "This window only displays; it cannot trade." in source
    assert "requestImmediateCapture" not in source
    assert "EXECUTE_ORDER" not in source
    assert "requestGesture" not in source
    assert "dispatchGesture" not in source
