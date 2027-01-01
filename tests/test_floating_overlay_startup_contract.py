from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVICE = ROOT / "android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt"
ACTIVITY = ROOT / "app/src/main/java/com/povertykiller/app/MainActivity.kt"
DASHBOARD = ROOT / "app/src/main/assets/index.html"


def test_floating_service_does_not_silently_swallow_startup_or_attach_failures():
    source = SERVICE.read_text(encoding="utf-8")
    assert "Floating control service startup failed:" in source
    assert "Floating control could not attach:" in source
    assert "KEY_LAST_ERROR" in source
    assert "lastError(context: android.content.Context)" in source
    assert "@Volatile private var overlayAttached = false" in source
    assert "@JvmStatic fun isRunning(): Boolean = overlayAttached" in source
    assert "overlayAttached = false" in source


def test_floating_toggle_starts_service_on_main_thread_and_reports_real_attachment():
    source = ACTIVITY.read_text(encoding="utf-8")
    assert "runOnUiThread { startOverlayControlService() }" in source
    assert 'put("serviceRunning", running)' in source
    assert 'put("lastError", lastError)' in source
    assert 'getBoolean("overlay_enabled", false)' in source


def test_dashboard_shows_live_overlay_state_and_failure_reason():
    source = DASHBOARD.read_text(encoding="utf-8")
    assert "ON · floating button attached and ready" in source
    assert "waiting for Android window attachment…" in source
    assert "state.overlayRequested=!!d.requested" in source
    assert "STARTING…" in source
    assert "setTimeout(refreshOverlay,3000)" in source
    assert "d.lastError" in source
    assert "classList.toggle('off',!state.overlayEnabled)" in source


def test_floating_bubble_keeps_native_drag_and_tap_controls():
    source = SERVICE.read_text(encoding="utf-8")
    assert "chip.setOnTouchListener(BubbleTouch())" in source
    assert "shape = GradientDrawable.RECTANGLE" in source
    assert "setColor(0xBFFF8500.toInt())" in source
    assert "handler.post {" in source
    assert "handler.postDelayed({" in source
    assert "}, 120L)" in source
    assert "WindowManager is not initialized" in source
    assert "tap to open controls · drag to move" in source
    assert "Floating oval" not in source
    assert "wm?.updateViewLayout(view, params)" in source
    assert "toggleMenu()" in source
    assert "snapBubbleToNearestEdge(view, params)" in source
