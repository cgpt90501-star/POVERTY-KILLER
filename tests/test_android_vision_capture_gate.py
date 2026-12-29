from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


def test_mt5_capture_permission_is_blocked_without_a_real_vision_processor():
    source = (
        ROOT
        / "android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionPermissionFlow.kt"
    ).read_text(encoding="utf-8")
    guard = source.index(
        "if (!PovertyKillerRuntimeStatus.snapshot().visionProcessorConfigured)"
    )
    consent = source.index("launchCaptureConsent()", guard)
    assert guard < consent
    assert "Screen capture was not started." in source
    assert "MainActivity.dispatchFromRuntime()" in source


def test_ai_capture_status_is_cleared_when_vision_processor_is_missing():
    source = (
        ROOT
        / "android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionPermissionFlow.kt"
    ).read_text(encoding="utf-8")
    guard = source.index(
        "if (!PovertyKillerRuntimeStatus.snapshot().visionProcessorConfigured)"
    )
    blocked_path = source[guard : source.index("launchCaptureConsent()", guard)]
    assert "PovertyKillerRuntimeStatus.clearVision(message)" in blocked_path
    assert "onStatus(false, message)" in blocked_path
