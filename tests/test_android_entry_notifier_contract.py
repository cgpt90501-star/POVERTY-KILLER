"""Contract checks for the quiet entry-signal sound cue."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def source(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


def test_entry_signal_notifier_is_quiet_two_seconds_and_sound_only():
    notifier = source("android-integration/src/main/java/com/povertykiller/runtime/EntrySignalNotifier.kt")
    assert "SOUND_DURATION_MS = 2_000" in notifier
    assert "SOUND_VOLUME = 35" in notifier
    assert "AudioManager.STREAM_NOTIFICATION" in notifier
    assert "ToneGenerator.TONE_PROP_BEEP" in notifier
    assert "startTone(ToneGenerator.TONE_PROP_BEEP, SOUND_DURATION_MS)" in notifier
    assert "NotificationManager" not in notifier
    assert "Notification.Builder" not in notifier


def test_only_accepted_active_verified_buy_or_sell_signals_can_play_sound():
    status = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeStatus.kt")
    assert "accepted && screenVerified && identityMatches && current.robotRunning" in status
    assert 'normalizedDecision in setOf("BUY", "SELL")' in status
    assert "EntrySignalNotifier.play(normalizedDecision, normalizedSymbol, normalizedTimeframe)" in status
    assert "EntrySignalNotifier.play" in status


def test_repeated_same_entry_signal_is_suppressed():
    notifier = source("android-integration/src/main/java/com/povertykiller/runtime/EntrySignalNotifier.kt")
    assert "DUPLICATE_SUPPRESSION_MS = 90_000L" in notifier
    assert 'key == lastSignalKey' in notifier
    assert "lastPlayedAtMs = now" in notifier
