from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVICE = ROOT / "android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt"
ACTIVITY = ROOT / "app/src/main/java/com/povertykiller/app/MainActivity.kt"
DASHBOARD = ROOT / "app/src/main/assets/index.html"


def test_floating_service_does_not_silently_swallow_startup_or_attach_failures():
    source = SERVICE.read_text(encoding="utf-8")
    assert "Floating control startup failed:" in source
    assert "Floating oval could not attach:" in source
    assert "KEY_LAST_ERROR" in source
    assert "lastError(context: android.content.Context)" in source


def test_floating_toggle_starts_service_on_main_thread_and_reports_real_attachment():
    source = ACTIVITY.read_text(encoding="utf-8")
    assert "runOnUiThread { startOverlayControlService() }" in source
    assert 'put("serviceRunning", running)' in source
    assert 'put("lastError", lastError)' in source
    assert 'getBoolean("overlay_enabled", false)' in source


def test_dashboard_shows_live_overlay_state_and_failure_reason():
    source = DASHBOARD.read_text(encoding="utf-8")
    assert "ON · floating button attached and ready" in source
    assert "Starting floating button · checking attachment…" in source
    assert "d.lastError" in source
    assert "classList.toggle('off',!state.overlayEnabled)" in source
