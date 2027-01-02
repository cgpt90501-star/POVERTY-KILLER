from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read_source(relative: str) -> str:
    return (ROOT / relative).read_text(encoding="utf-8")


def test_floating_remote_single_action_buttons_use_verified_visual_controller():
    overlay = read_source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    brain = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert 'addGridButton(second, "BUY  TEST"' in overlay
    assert 'addGridButton(second, "SELL  TEST"' in overlay
    assert 'addGridButton(second, "CLOSE  TEST"' in overlay
    assert "queueOverlayTestAction(action: String)" in overlay
    assert 'saveGuidanceTask(payload.toString(), "EXECUTE_ORDER"' in overlay
    assert "A gesture is not proof" in overlay
    assert "command_id" in brain and "verified_command_id" in brain
def test_demo_test_preserves_mt5_configured_volume_without_account_type_gate():
    engine = read_source("android-integration/src/main/java/com/povertykiller/runtime/DemoTradingTestEngine.kt")
    processor = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "preserve the lot size already configured" in engine
    assert "never hardcode or substitute a volume" in engine
    assert 'result.accountMode != "DEMO"' not in engine
    assert 'accountMode == "DEMO"' not in processor


def test_pnl_thresholds_trigger_automatic_close_and_stop_on_failure():
    engine = read_source("android-integration/src/main/java/com/povertykiller/runtime/DemoTradingTestEngine.kt")
    observer = read_source("android-integration/src/main/java/com/povertykiller/runtime/RobotLocalObservationEngine.kt")
    runner = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert '"PNL_ABOVE", 0.05' in engine
    assert '"PNL_BELOW", -0.10' in engine
    assert "if (demoPnlTriggered) DemoTradingTestEngine.onPnlWatchTriggered(context)" in observer
    assert 'item.optString("id").startsWith("demo-")' in observer
    assert "RobotLocalObservationEngine.replaceGeminiWatchConditions(appContext, result.watchConditions)" in runner
    assert "Remaining stages stopped" in engine


def test_sl_tp_evidence_is_required_when_gemini_task_requests_both():
    brain = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert 'expected.optBoolean("require_sl_tp", false)' in brain
    assert "requiredSlTpVisible" in brain


def test_failed_test_step_saves_screenshot_and_journals_path():
    processor = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    ledger = read_source("android-integration/src/main/java/com/povertykiller/runtime/RobotExecutionLedger.kt")
    assert "attachFailureScreenshot" in processor
    assert "Screenshot saved in Pictures/POVERTY KILLER Test Failures" in processor
    assert 'put("screenshotPath"' in ledger
    assert "MediaStore.Images.Media.EXTERNAL_CONTENT_URI" in ledger
    assert 'put("screenshotPath", screenshotReference)' in ledger


def test_test_trading_closes_both_sl_tp_positions_before_reporting_success():
    engine = read_source("android-integration/src/main/java/com/povertykiller/runtime/DemoTradingTestEngine.kt")
    assert '"BUY_SLTP_CLOSE"' in engine
    assert '"SELL_SLTP_CLOSE"' in engine
    assert 'queue(app, "CLOSE", false' in engine
    assert "both test positions were closed" in engine


def test_test_trading_stops_if_visible_pnl_never_reaches_a_threshold():
    engine = read_source("android-integration/src/main/java/com/povertykiller/runtime/DemoTradingTestEngine.kt")
    assert "WATCH_TIMEOUT_MS = 300000L" in engine
    assert 'putLong("watchStartedAt"' in engine
    assert '"BUY_TIMEOUT_CLOSE"' in engine and '"SELL_TIMEOUT_CLOSE"' in engine
    assert 'queue(app, "CLOSE", false' in engine
    assert "Verify the matching position is CLOSED from a fresh MT5 screenshot" in engine
    assert "TEST_TIMEOUT_CLEANED" in engine


def test_automatic_mode_allows_verified_chart_position_management_while_waiting_for_entries():
    runner = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    brain = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert 'result.robotAction !in setOf("TAP", "SWIPE", "TYPE_TEXT")' in runner
    assert "WAIT means no new entry is justified by Gemini's visual analysis" in brain
    assert "independent Robot manages its own strategy and positions" in brain
    assert 'val robotAction = "WAIT"' in brain


def test_gemini_accepts_non_chart_mt5_navigation_only_with_wait_decision():
    brain = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert 'val modelMt5ScreenVisible = parsed.optBoolean("mt5_screen_visible", false)' in brain
    assert 'val screenContextOk = visible || (modelMt5ScreenVisible && decision == "WAIT")' in brain
    assert "val accepted = mt5ScreenVisible && frameStillFresh && decisionOk && screenContextOk" in brain


def test_legacy_start_automatic_uses_the_same_connected_start_session_path():
    activity = read_source("app/src/main/java/com/povertykiller/app/MainActivity.kt")
    assert "fun startAutomatic(): String = startSession()" in activity
