from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read_source(relative: str) -> str:
    return (ROOT / relative).read_text(encoding="utf-8")


def test_floating_test_trading_is_one_button_without_substep_overlays():
    overlay = read_source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    engine = read_source("android-integration/src/main/java/com/povertykiller/runtime/DemoTradingTestEngine.kt")
    assert 'menuButton("TEST TRADING"' in overlay
    assert "startDemoTradingTest()" in overlay
    assert "DemoTradingTestEngine.start(applicationContext)" in overlay
    assert "No orders were sent." in engine


def test_gemini_automatic_mode_is_owner_enabled_and_demo_gated():
    source = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    brain = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    mode = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiAutoMode.kt")
    assert "GeminiAutoMode.isEnabled()" in source
    assert "result.accountMode != \"DEMO\"" in source
    assert "Examine BOTH BUY and SELL opportunities" in brain
    assert "accountMode == \"DEMO\"" in brain
    assert "fun setEnabled(context: Context, value: Boolean)" in mode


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

def test_failed_screenshot_is_saved_in_gallery_and_linked_in_journal():
    ledger = read_source("android-integration/src/main/java/com/povertykiller/runtime/RobotExecutionLedger.kt")
    assert "MediaStore.Images.Media.EXTERNAL_CONTENT_URI" in ledger
    assert "Environment.DIRECTORY_PICTURES + \"/POVERTY KILLER Test Failures\"" in ledger
    assert 'put("screenshotPath", screenshotReference)' in ledger
