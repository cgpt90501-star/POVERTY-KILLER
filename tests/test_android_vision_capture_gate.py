from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


def test_robot_screen_recording_permission_is_independent_of_gemini():
    source = (
        ROOT
        / "android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionPermissionFlow.kt"
    ).read_text(encoding="utf-8")
    assert "launchCaptureConsent()" in source
    assert "visionProcessorConfigured" not in source
    assert "Robot rolling recording is starting" in source
    assert "Screen-recording permission was declined" in source


def test_body_start_session_does_not_require_gemini_key():
    source = (
        ROOT / "app/src/main/java/com/povertykiller/app/MainActivity.kt"
    ).read_text(encoding="utf-8")
    start_session = source.split("fun startSession(): String", 1)[1].split("fun stopSession(): String", 1)[0]
    assert "geminiKeyStore.hasKey()" not in start_session
    assert "visionPermissionFlow.request()" in start_session
    assert "Robot body will start independently" in start_session
