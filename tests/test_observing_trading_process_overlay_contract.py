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
    assert "BodyScreenFrameCache.latestFrame()" in source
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

def test_observing_chart_uses_existing_recording_frames_not_gemini_stills():
    source = OVERLAY.read_text(encoding="utf-8")
    assert "BodyScreenFrameCache.latestFrame()" in source
    assert "System.currentTimeMillis() - latest.second > 1_000L" in source
    assert "Mt5ChartFrameProcessor.cropForDisplay(bytes)" in (ROOT / "android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt").read_text(encoding="utf-8")
    cropper = (ROOT / "android-integration/src/main/java/com/povertykiller/runtime/Mt5ChartFrameProcessor.kt").read_text(encoding="utf-8")
    assert "CHART_TOP_RATIO = 0.145f" in cropper
    assert "CHART_BOTTOM_RATIO = 0.675f" in cropper
    assert "handler.postDelayed(this, 200L)" in source
    assert "FLAG_SECURE" not in source


def test_gemini_annotations_are_temporary_overlays_not_redrawn_candles():
    gemini = (ROOT / "android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt").read_text(encoding="utf-8")
    overlay = OVERLAY.read_text(encoding="utf-8")
    assert "You must NEVER create, redraw, recolour, smooth, replace or fabricate candles or EMA/RSI lines" in gemini
    assert "chart_annotations" in gemini
    assert "HORIZONTAL_LINE" in overlay and "TREND_LINE" in overlay
    assert "updated_at_epoch_ms" in overlay
    assert "annotations" in overlay


def test_stale_gemini_market_analysis_expires_to_wait_instead_of_reusing_old_levels():
    source = OVERLAY.read_text(encoding="utf-8")
    assert "ANALYSIS_GRACE_MS = 20_000L" in source
    assert "expectedInterval + ANALYSIS_GRACE_MS" in source
    assert 'put("decision", "WAIT")' in source
    assert 'put("chart_annotations", org.json.JSONArray())' in source
    assert 'put("analysis_fresh", false)' in source
    assert "WAITING FOR FRESH ANALYSIS" in source


def test_orange_floating_control_is_excluded_from_media_projection_evidence():
    source = CONTROL.read_text(encoding="utf-8")
    bubble = source.split("private fun showBubble()", 1)[1].split("private inner class BubbleTouch", 1)[0]
    assert 'text = "PK"' in bubble
    assert "FLAG_SECURE" not in bubble
    assert "chip.setOnTouchListener(BubbleTouch())" in bubble


def test_system_candle_window_uses_cropped_original_mt5_pixels_independent_of_gemini():
    service = (ROOT / "android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt").read_text(encoding="utf-8")
    cropper = (ROOT / "android-integration/src/main/java/com/povertykiller/runtime/Mt5ChartFrameProcessor.kt").read_text(encoding="utf-8")
    assert "BodyScreenRecordingBuffer.append(bytes, now)" in service
    assert "Mt5ChartFrameProcessor.cropForDisplay(bytes)" in service
    assert "BodyScreenFrameCache.store(chartFrame, now)" in service
    assert "CHART_BOTTOM_RATIO = 0.675f" in cropper
    assert "Bitmap.createBitmap(source, 0, top, source.width, bottom - top)" in cropper
    assert "No candles are" in cropper


def test_market_data_window_is_separately_scrollable_and_updates_from_analysis():
    source = OVERLAY.read_text(encoding="utf-8")
    assert "android.widget.ScrollView" in source
    assert "isVerticalScrollBarEnabled = true" in source
    assert "marketScroll" in source and "marketText" in source
    assert "updateMarketDataPanel()" in source
    assert "LIVE · independent of Gemini" in source
    assert "marketParams" in source
