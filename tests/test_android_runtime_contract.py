"""Regression checks for the Android AI/Robot integration boundary.

These tests protect the agreed separation until real providers are supplied:
AI receives in-memory chart frames; Robot receives its own market snapshots.
Neither missing provider may be represented as a successful connection.
"""
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


def source(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


def test_application_does_not_claim_unavailable_providers_are_configured():
    app = source("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    assert "vision = null" in app
    assert "robot = null" in app


def test_automatic_readiness_requires_verified_eurusd_supported_timeframe_and_both_providers():
    status = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeStatus.kt")
    assert "visionProcessorConfigured && captureActive" in status
    assert 'symbol == "EURUSD"' in status
    assert "SUPPORTED_MT5_TIMEFRAMES" in status
    assert "normalizedInstrument == \"EURUSD\"" in status
    assert "robotRunnerConfigured" in status
    assert "visionReady" in status
    assert "analysisAccepted" in status


def test_robot_interface_never_accepts_vision_frames():
    host_interface = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeHost.kt")
    robot = source("android-integration/src/main/java/com/povertykiller/runtime/RobotBackgroundService.kt")
    assert "fun onVisionFrame(jpeg: ByteArray" in host_interface
    assert "fun runRobotCycle()" in host_interface
    assert "onVisionFrame" not in robot
    assert "runRobotCycle()" in robot


def test_vision_frames_are_memory_only_and_cleared_after_processing():
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    assert "bytes.fill(0)" in capture
    assert "jpeg.fill(0)" in host
    assert "FileOutputStream" not in capture
    assert "openFileOutput" not in capture


def test_dashboard_manual_controls_do_not_authorize_execution():
    activity = source("app/src/main/java/com/povertykiller/app/MainActivity.kt")
    adapter = source("engine/runtime/manual_request_adapter.py")
    assert '.put("executionAuthorized", false)' in activity
    assert "never submits an order" in adapter



def test_floating_controls_have_independent_start_and_stop_and_truthful_status():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert 'menuButton("START"' in overlay
    assert 'menuButton("STOP"' in overlay
    assert "startButton" in overlay and "stopButton" in overlay
    assert "state.visionReady" in overlay
    assert "analysisAccepted" in source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeStatus.kt")
    assert "state.robotRunning" in overlay
    assert "AI NOT READY" in overlay
    assert "ROBOT STOPPED" in overlay
    assert "openAppForStart()" in overlay
    assert "stopSession()" in overlay


def test_groq_provider_is_not_claimed_connected_until_runtime_adapter_exists():
    app = source("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    voice = source("android-integration/src/main/java/com/povertykiller/runtime/VoiceConversationService.kt")
    assert "vision = null" in app
    assert "robot = null" in app
    assert "AI brain is not connected yet" in voice



def test_groq_vision_brain_supports_ai_selected_timeframes_and_indicators():
    brain = source("engine/ai/groq_trading_brain.py")
    assert 'DEFAULT_GROQ_VISION_MODEL = "qwen/qwen3.8-27b"' in brain
    assert "GROQ_API_KEY" in brain
    assert "requested_timeframes" in brain
    assert "requested_indicators" in brain
    assert "https://api.groq.com/openai/v1/chat/completions" in brain
    assert "Never claim an order was placed" in brain


def test_android_brain_accepts_supported_timeframes_and_parses_scan_requests():
    brain = source("app/src/main/java/com/povertykiller/ai/PovertyKillerBrain.kt")
    assert "SUPPORTED_TIMEFRAMES" in brain
    assert "SUPPORTED_INDICATORS" in brain
    assert 'parseStringList(json, "requested_timeframes"' in brain
    assert 'parseStringList(json, "requested_indicators"' in brain
    assert "request.timeframe.trim().uppercase(Locale.ROOT) !in SUPPORTED_TIMEFRAMES" in brain
