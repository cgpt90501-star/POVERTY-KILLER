from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RUNTIME = ROOT / "android-integration/src/main/java/com/povertykiller/runtime"


def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


def test_system_b_is_installed_without_starting_gemini_worker():
    app = read("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    assert "BodyRuntimeCoordinator.initialize(this)" in app
    assert "vision = null" in app
    assert "robot = null" in app
    assert "GeminiVisionFrameProcessor" not in app


def test_strategy_catalog_is_disabled_and_unvalidated_by_default():
    source = (RUNTIME / "BodyStrategyCatalog.kt").read_text(encoding="utf-8")
    assert "val templates = listOf(" in source
    assert source.count("BodyStrategyTemplate(") >= 31
    assert '.put("enabled", false)' in source
    assert '.put("validation", "NOT_VALIDATED")' in source
    assert "requiredEvidence" in source


def test_learning_ledger_persists_lessons_and_measured_demo_outcomes():
    source = (RUNTIME / "BodyLearningEngine.kt").read_text(encoding="utf-8")
    assert "fun recordLesson(" in source
    assert "fun recordOutcome(" in source
    assert "fun performance(" in source
    assert "MIN_REVIEW_SAMPLES = 30" in source
    assert "MIN_PROFIT_FACTOR = 1.20" in source
    assert "Owner approval and forward DEMO validation remain required." in source
    assert "outcomeR.isFinite()" in source


def test_robot_local_eyes_feed_body_coordinator_without_gemini():
    service = (RUNTIME / "RobotBackgroundService.kt").read_text(encoding="utf-8")
    coordinator = (RUNTIME / "BodyRuntimeCoordinator.kt").read_text(encoding="utf-8")
    assert "BodyRuntimeCoordinator.initialize(applicationContext)" in service
    assert "BodyRuntimeCoordinator.onScreenObservation" in service
    assert "RobotLocalObservationEngine.observe" in coordinator
    assert "Gemini" in coordinator


def test_voice_commands_can_save_and_recall_lessons_and_strategy_templates():
    source = (RUNTIME / "BodyCommandController.kt").read_text(encoding="utf-8")
    assert 'normalized.startsWith("learn ")' in source
    assert "BodyLearningEngine.recordLesson" in source
    assert "BodyLearningEngine.recentLessons" in source
    assert "BodyStrategyCatalog.snapshot" in source


def test_body_memory_and_screen_frames_remain_bounded_and_local():
    memory = (RUNTIME / "BodyMemoryStore.kt").read_text(encoding="utf-8")
    recording = (RUNTIME / "BodyScreenRecordingBuffer.kt").read_text(encoding="utf-8")
    assert "MAX_RECORDS = 500" in memory
    assert "MAX_FRAMES = 60" in recording
    assert "MAX_BYTES = 8 * 1024 * 1024" in recording
    assert "removed.jpeg.fill(0)" in recording



def test_local_strategy_evaluator_requires_verified_market_evidence_and_never_executes():
    evaluator = (RUNTIME / "BodyStrategyEvaluator.kt").read_text(encoding="utf-8")
    coordinator = (RUNTIME / "BodyRuntimeCoordinator.kt").read_text(encoding="utf-8")
    assert "fun assess(input: BodyMarketEvidence)" in evaluator
    assert "EMA 50/200" in evaluator
    assert "RSI/ATR 14" in evaluator
    assert "highImpactNewsBlocked" in evaluator
    assert "dailyLosses >= 2" in evaluator
    assert "dailyEntries >= 3" in evaluator
    assert "openPositions >= 1" in evaluator
    assert "plannedRiskPercent > 1.0" in evaluator
    assert "martingaleActive" in evaluator
    assert "maxEmaDistance" in evaluator
    assert "nextStructureDistance" in evaluator
    assert "bullishRetest" in evaluator and "bearishRetest" in evaluator
    assert "executionAuthorized: Boolean = false" in evaluator
    assert "fun assessMarket(context: Context, evidence: BodyMarketEvidence)" in coordinator
    assert "RobotInstructionRouter" not in evaluator



def test_body_ocr_samples_rolling_stream_without_overlapping_or_leaking_frames():
    service = (RUNTIME / "RobotBackgroundService.kt").read_text(encoding="utf-8")
    assert "BODY_OBSERVER_INTERVAL_MS = 200L" in service
    assert "ocrBusy.compareAndSet(false, true)" in service
    assert "frame.jpeg.fill(0)" in service
    assert "ocrBusy.set(false)" in service
