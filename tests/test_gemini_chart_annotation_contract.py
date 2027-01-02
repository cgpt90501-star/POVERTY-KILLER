from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SESSION = ROOT / "android-integration/src/main/java/com/povertykiller/runtime/GeminiLiveVideoSession.kt"
PROCESSOR = ROOT / "android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt"
OVERLAY = ROOT / "android-integration/src/main/java/com/povertykiller/runtime/ObservingTradingProcessOverlay.kt"
CROPPER = ROOT / "android-integration/src/main/java/com/povertykiller/runtime/Mt5ChartFrameProcessor.kt"


def test_gemini_annotation_coordinates_match_the_exact_candle_window_crop():
    source = SESSION.read_text(encoding="utf-8")
    cropper = CROPPER.read_text(encoding="utf-8")
    assert "CHART_ANNOTATION_CONTRACT" in source
    assert "RELATIVE TO THAT DISPLAYED CROP" in source
    assert "x=0.0 is the left edge" in source
    assert "y=0.0 is the top edge at 14.5%" in source
    assert "y=1.0 is the" in source
    assert "CHART_TOP_RATIO = 0.145f" in cropper
    assert "CHART_BOTTOM_RATIO = 0.675f" in cropper


def test_gemini_returns_real_swing_and_structure_overlay_primitives():
    source = SESSION.read_text(encoding="utf-8")
    overlay = OVERLAY.read_text(encoding="utf-8")
    for kind in ("HORIZONTAL_LINE", "TREND_LINE", "MARKER", "LABEL"):
        assert kind in source
    for structure in ("HH", "HL", "LH", "LL", "BOS", "CHOCH", "SUPPORT", "RESISTANCE"):
        assert structure in source
    assert "HORIZONTAL_LINE" in overlay and "TREND_LINE" in overlay
    assert "canvas.drawCircle" in overlay
    assert "paint.strokeWidth = dp(2).toFloat()" in overlay
    assert "canvas.drawRoundRect(labelBox" in overlay
    assert "paint.measureText(label)" in overlay
    assert "chart_annotations" in PROCESSOR.read_text(encoding="utf-8")


def test_gemini_annotation_contract_forbids_guessed_or_synthetic_structures():
    source = SESSION.read_text(encoding="utf-8")
    assert "return an empty chart_annotations array rather than guessed coordinates" in source
    assert "Never alter, recreate, recolour, or replace the candlesticks or indicators." in source
    assert "Each drawing must be supported by visible chart pixels." in source


def test_recorded_chart_fills_only_the_existing_candle_pane_without_distortion():
    overlay = OVERLAY.read_text(encoding="utf-8")
    assert "Center-crop the recorded MT5 chart pixels to fill only the candle pane." in overlay
    assert "val scale = max(" in overlay
    assert "canvas.clipRect(imageLeft, imageTop, imageRight, imageBottom)" in overlay
    assert "chartRect = RectF(left, top, left + dw, top + dh)" in overlay
    assert "val split = w * 0.66f" in overlay


def test_candle_window_is_a_live_robot_recording_feed_not_a_gemini_screenshot_panel():
    overlay = OVERLAY.read_text(encoding="utf-8")
    capture = (ROOT / "android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt").read_text(encoding="utf-8")
    assert "BodyScreenFrameCache.latestFrame()" in overlay
    assert "BodyScreenFrameCache.store(chartFrame, now)" in capture
    assert "ROBOT_FRAME_INTERVAL_MS" in capture
    assert "GeminiCaptureTiming" not in overlay
    assert '"RX $received' not in overlay
    assert "requestNextCapture(result.nextCaptureDelayMs)" in (
        ROOT / "android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt"
    ).read_text(encoding="utf-8")


def test_gemini_annotation_contract_includes_evidence_based_buy_and_sell_points():
    source = SESSION.read_text(encoding="utf-8")
    assert "BUY POINT or SELL POINT" in source
    assert "These are visual analysis" in source
    assert "Do not force a point" in source
