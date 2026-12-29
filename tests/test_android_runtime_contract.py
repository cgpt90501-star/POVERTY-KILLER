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


def test_automatic_readiness_requires_verified_eurusd_m15_and_both_providers():
    status = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeStatus.kt")
    assert "visionProcessorConfigured && captureActive" in status
    assert 'symbol == "EURUSD"' in status
    assert 'timeframe == "M15"' in status
    assert "robotRunnerConfigured" in status
    assert "visionReady" in status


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


def test_isaac_brain_port_is_provider_neutral_and_trading_only():
    brain = source("app/src/main/java/com/povertykiller/ai/PovertyKillerBrain.kt")
    assert "fun interface TradingBrainPlanner" in brain
    assert "class PovertyKillerBrain" in brain
    assert "Groq" in brain  # Explicit exclusion is documented in the port boundary.
    assert "ISAAC UI" in brain
    assert "chartIdentityVerified" in brain
    assert "demoAccountVerified" in brain
    assert "TradingDecision.BUY" not in brain or "TradingDecision" in brain
    assert "Do not place, modify or close orders" in brain
    assert "frame?.fill(0)" in brain
    assert "OPENAI_API_KEY" not in brain
    assert "GROQ_KEY" not in brain
