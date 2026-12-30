from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read_source(relative: str) -> str:
    return (ROOT / relative).read_text(encoding="utf-8")


def test_manual_demo_press_test_has_exact_four_controls():
    source = read_source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert "MT5 DEMO PRESS TEST" in source
    assert 'queueTest("BUY", "READY_BUY", "WAIT_BUY_VERIFIED")' in source
    assert 'queueTest("CLOSE", "WAIT_BUY_VERIFIED", "WAIT_CLOSE_BUY_VERIFIED")' in source
    assert 'queueTest("SELL", "WAIT_CLOSE_BUY_VERIFIED", "WAIT_SELL_VERIFIED")' in source
    assert 'queueTest("CLOSE", "WAIT_SELL_VERIFIED", "WAIT_CLOSE_SELL_VERIFIED")' in source
    assert '.put("symbol", "EURUSD")' in source
    assert '.put("lot", 0.01)' in source


def test_robot_cannot_trade_without_an_explicit_test_task():
    source = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert 'activeTestTask?.kind != "EXECUTE_ORDER"' in source
    assert "no strategy or monitoring action is allowed" in source
    assert 'it.optString("stage") == "FAILED"' in source
    assert "no automatic retry" in source


def test_vision_requires_demo_and_disables_watch_conditions():
    source = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert 'accountMode == "DEMO"' in source
    assert 'val watchConditions = emptyList<RobotWatchCondition>()' in source
    assert "MANUAL DEMO PRESS-TEST MODE IS ACTIVE" in source
    assert 'val decision = "WAIT"' in source


def test_failed_test_step_saves_screenshot_and_journals_path():
    processor = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    ledger = read_source("android-integration/src/main/java/com/povertykiller/runtime/RobotExecutionLedger.kt")
    runner = read_source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert "attachFailureScreenshot" in processor
    assert "Screenshot saved in Pictures/POVERTY KILLER Test Failures" in processor
    assert 'put("screenshotPath"' in ledger
    assert 'ledger.record(instruction.id, "FAILED", "TEST $failedAction press failed:' in runner


def test_failed_screenshot_is_saved_in_gallery_and_linked_in_journal():
    ledger = read_source("android-integration/src/main/java/com/povertykiller/runtime/RobotExecutionLedger.kt")
    assert "MediaStore.Images.Media.EXTERNAL_CONTENT_URI" in ledger
    assert "Environment.DIRECTORY_PICTURES + \"/POVERTY KILLER Test Failures\"" in ledger
    assert 'put("screenshotPath", screenshotReference)' in ledger
