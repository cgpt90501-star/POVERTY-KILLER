from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read_source(relative: str) -> str:
    return (ROOT / relative).read_text(encoding="utf-8")


def test_test_trading_is_one_tap_and_uses_automatic_demo_controller():
    overlay = read_source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    engine = read_source("android-integration/src/main/java/com/povertykiller/runtime/DemoTradingTestEngine.kt")
    assert 'menuButton("TEST TRADING"' in overlay
    assert "startDemoTradingTest()" in overlay
    assert "DemoTradingTestEngine.start(applicationContext)" in overlay
    assert "automatic_test_active" in engine
    assert "BUY_OPEN" in engine and "SELL_OPEN" in engine
    assert "BUY_SLTP" in engine and "SELL_SLTP" in engine
    assert "ALL TESTS PASSED" in engine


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
    assert "DemoTradingTestEngine.onPnlWatchTriggered(context)" in observer
    assert "demoTestOwnsPnlWatch" in runner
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
