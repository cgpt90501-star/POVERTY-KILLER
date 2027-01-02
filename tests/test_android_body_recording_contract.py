from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RUNTIME = ROOT / "android-integration/src/main/java/com/povertykiller/runtime"


def read(name: str) -> str:
    return (RUNTIME / name).read_text(encoding="utf-8")


def test_robot_has_bounded_continuous_screen_recording_buffer():
    source = read("BodyScreenRecordingBuffer.kt")
    assert "MAX_FRAMES" in source
    assert "MAX_BYTES" in source
    assert "MIN_FRAME_INTERVAL_MS = 200L" in source
    assert "fun after(" in source
    assert "fun latest(" in source


def test_media_projection_keeps_robot_recording_and_sends_only_still_jpeg_to_gemini():
    source = read("Mt5VisionCaptureService.kt")
    assert "setOnImageAvailableListener" in source
    assert "BodyScreenRecordingBuffer.append" in source
    assert "host.onVisionFrame(latest.first, latest.second)" in source
    assert "latestGeminiJpeg = bytes.copyOf()" in source
    assert "fun latestGeminiScreenshot(): Pair<ByteArray, Long>?" in source
    assert "One fresh, unmodified full-display screenshot sent to Gemini" in source
    assert "Robot's persistent rolling evidence remains MT5-only" in source
    live = read("GeminiLiveVideoSession.kt")
    assert "generateContent" in live and "image/jpeg" in live
    assert "realtimeInput" not in live


def test_robot_body_runs_local_ocr_without_gemini_gate():
    service = read("RobotBackgroundService.kt")
    assert "BodyScreenTextRecognizer" in service
    assert "BodyScreenRecordingBuffer.latest()" in service
    assert "System B body is running independently" in service
    assert "snapshot().canStartAutomatic" not in service


def test_body_has_local_hands_for_coordinates_and_accessibility_text_controls():
    router = read("RobotInstructionRouter.kt")
    hands = read("Mt5RobotAccessibilityService.kt")
    controller = read("BodyCommandController.kt")
    assert "CLICK_TEXT" in router
    assert "clickVisibleText" in hands
    assert "dispatchTap" in hands and "dispatchSwipe" in hands
    assert "launchInstalledApp" in controller
    assert "RobotInstructionRouter(context).execute(instruction)" in controller


def test_owner_eurusd_strategy_is_stored_as_full_versioned_rule_set():
    source = read("BodyStrategyLibrary.kt")
    required = [
        "emaFast = 50", "emaSlow = 200", "rsiPeriod = 14", "atrPeriod = 14",
        "structureLookbackCandles = 5", "riskPercent = 1.0",
        "stopMinPips = 12.0", "stopMaxPips = 18.0",
        "maxDailyLosses = 2", "maxDailyEntries = 3",
        "dailyLossStopPercent = 3.0", "dailyProfitProtectionPercent = 4.0",
        "London 10:00–13:00 EAT", "New York 15:30–19:00 EAT",
        "close 50% at 2R", "4R", "Martingale: prohibited",
        "30-minute blackout around high-impact news",
    ]
    for item in required:
        assert item in source


def test_voice_routes_spoken_conversation_to_gemini_and_speaks_reply():
    source = read("VoiceConversationService.kt")
    assert "geminiChat.send(spoken)" in source
    assert "GeminiGuidanceChatClient" in source
    assert "PK-Gemini-Voice" in source
    assert "TextToSpeech" in source



def test_body_capture_and_voice_do_not_require_gemini_key():
    permission = read("Mt5VisionPermissionFlow.kt")
    activity = (ROOT / "app/src/main/java/com/povertykiller/app/MainActivity.kt").read_text(encoding="utf-8")
    start_session = activity.split("fun startSession(): String", 1)[1].split("fun stopSession(): String", 1)[0]
    assert "visionProcessorConfigured" not in permission
    assert "geminiKeyStore.hasKey()" not in start_session
    assert "Robot body started independently" in activity


def test_local_voice_can_read_screen_and_use_semantic_clicks():
    controller = read("BodyCommandController.kt")
    assert "what do you see" in controller
    assert "readVisibleText(2500)" in controller
    assert "RobotActionType.CLICK_TEXT" in controller
    assert "launchInstalledApp" in controller
