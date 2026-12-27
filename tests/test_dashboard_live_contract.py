"""Regression checks for the original-artwork dashboard and live data contract."""
from pathlib import Path


def test_android_and_web_dashboards_stay_identical():
    android = Path("app/src/main/assets/index.html").read_text(encoding="utf-8")
    web = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert android == web


def test_original_artwork_is_still_the_visual_base():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert '<img class="art" src="bot-b-original.jpg"' in html
    assert 'id="instrumentText"' in html
    assert 'FOREX · EUR/USD' in html


def test_live_values_require_verified_demo_and_fresh_quote():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert "d.environment==='DEMO'" in html
    assert "d.accountVerified===true" in html
    assert "d.observedAt||''" in html
    assert "LIMITS.quoteAgeMs" in html
    assert "pk:connection-error" in html
    assert "pk:engine-status" in html
    assert "pk:manual-order-result" in html


def test_no_fake_startup_market_readings_or_false_ai_running_state():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert 'id="price">—</div>' in html
    assert 'id="rsiValue">—</div>' in html
    assert 'id="aiCaption" aria-live="polite">AI WAITING</div>' in html
    assert "setAIState('STOPPED','AI WAITING')" in html


def test_each_fresh_snapshot_clears_omitted_indicators():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    assert "function clearDisplayedReadings()" in html
    assert "// Each accepted snapshot replaces the prior snapshot completely" in html
    assert "delete el.dataset.live" in html


def test_unconnected_dashboard_masks_all_artwork_sample_values_and_disables_controls():
    html = Path("dashboard-code/index.html").read_text(encoding="utf-8")
    for element in ("slInput", "tpInput", "setRisk", "aiButton", "buyOrder", "sellOrder", "lotMinus", "lotPlus"):
        tag = next(line for line in html.splitlines() if f'id="{element}"' in line)
        assert "disabled" in tag
    assert 'id="lotValue"></div>' in html
    assert 'id="slInput" type="number"' in html and 'placeholder="" disabled' in html
    assert 'id="tpInput" type="number"' in html and 'placeholder="" disabled' in html
    assert ".rsi,.rsiState,.ma1,.ma2,.buyStrength,.sellStrength,.price,.spread,.session,.timeframe,.trend,.lotValue{background:rgba(4,7,10,.98)" in html
    assert ".input{background:rgba(4,7,10,.98)" in html
    assert "No trading or AI controls are enabled until their real native services are implemented and verified." in html
