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


def test_observing_overlay_displays_fresh_mt5_frame_and_gemini_chart_structure():
    source = OVERLAY.read_text(encoding="utf-8")
    assert "LatestMt5FrameCache.snapshot()" in source
    assert "BitmapFactory.decodeByteArray" in source
    assert "ChartAnalysisSnapshot.latest()" in source
    for field in ("trend_structure", "swing_highs", "swing_lows", "support_levels",
                  "resistance_levels", "ema_summary", "rsi_summary", "signal_status"):
        assert field in source
    assert "FLAG_NOT_TOUCHABLE" in source
    assert "EXECUTE_ORDER" not in source
    assert "requestGesture" not in source
    assert "dispatchGesture" not in source


def test_chart_analysis_snapshot_does_not_invent_missing_values():
    source = OVERLAY.read_text(encoding="utf-8")
    assert 'parsed.optString("swing_highs", "Not confirmed")' in source
    assert 'parsed.optString("support_levels", "Not confirmed")' in source
    assert 'parsed.optString("ema_summary", "Not readable")' in source
