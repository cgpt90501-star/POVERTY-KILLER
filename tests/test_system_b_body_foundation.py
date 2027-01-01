from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RUNTIME = ROOT / "android-integration/src/main/java/com/povertykiller/runtime"


def read(path: str) -> str:
    candidate = ROOT / path
    if not candidate.exists():
        candidate = RUNTIME / path
    return candidate.read_text(encoding="utf-8")


def test_system_b_installs_gemini_vision_and_robot_adapters():
    app = read("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    assert "BodyRuntimeCoordinator.initialize(this)" in app
    assert "GeminiVisionFrameProcessor(keyStore, memory, ledger)" in app
    assert "GeminiScreenRobotRunner(this)" in app
    assert "vision = vision" in app
    assert "robot = robot" in app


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
    assert "BodyRiskCalculator.riskPercent(input, stopPips)" in evaluator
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



def test_gemini_body_training_has_25_mt5_15_strategy_and_10_eyes_hands_questions():
    training = (RUNTIME / "GeminiBodyTrainingEngine.kt").read_text(encoding="utf-8")
    question_block = training.split("private val questions = listOf(", 1)[1].split("\n    )", 1)[0]
    questions = [line for line in question_block.splitlines() if line.strip().endswith(",")]
    assert len(questions) == 50
    mt5_questions = questions[:25]
    assert any("BUY" in q for q in mt5_questions)
    assert any("SELL" in q for q in mt5_questions)
    assert any("Stop Loss" in q for q in mt5_questions)
    assert any("Take Profit" in q for q in mt5_questions)
    assert any("close-position" in q for q in mt5_questions)
    assert "in 0..24 -> \"MT5_UI_TRAINING\"" in training
    assert "in 25..39 -> \"TRADING_STRATEGY_TRAINING\"" in training
    assert "else -> \"BODY_EYES_HANDS_TRAINING\"" in training
    strategy_questions = questions[25:40]
    body_questions = questions[40:50]
    assert any("EMA 50" in q for q in strategy_questions)
    assert any("losing position" in q for q in strategy_questions)
    assert any("Stop Loss" in q for q in strategy_questions)
    assert any("WAIT" in q for q in strategy_questions)
    assert any("fresh screenshot" in q for q in body_questions)
    assert any("scroll" in q.lower() for q in body_questions)
    assert any("screen recording" in q.lower() for q in body_questions)
    assert "SESSION_MINIMUM_MS = 120_000L" in training
    assert "if (stopRequested)" in training
    assert "QUESTION_INTERVAL_MS = 2_400L" in training
    assert "BodyScreenRecordingBuffer.latest()" in training
    assert "activePackage() == RobotInstructionRouter.MT5_PACKAGE" in training
    assert "FRAME_WAIT_MS = 120_000L" in training
    assert "Switch to MetaTrader 5" in training
    assert "inline_data" in training and "image/jpeg" in training
    assert "BodyLearningEngine.recordLesson(" in training
    assert "strategyId = category" in training
    assert "No MT5 action was sent." in training

def test_gemini_training_is_read_only_and_cannot_issue_robot_or_trade_actions():
    training = (RUNTIME / "GeminiBodyTrainingEngine.kt").read_text(encoding="utf-8")
    prompt = training.split("private fun requestGemini", 1)[1]
    assert "do not place, modify or close an order" in prompt
    assert "GENERAL EDUCATION appropriate to the category" in prompt
    assert "Never claim general guidance was confirmed by this screenshot." in prompt
    assert "do not request a tap" in prompt
    assert ".put(\"tools\"" not in training
    assert "execute_order" not in training
    assert "RobotInstructionRouter(" not in training
    assert "RobotInstructionRouter.MT5_PACKAGE" in training


def test_stored_gemini_training_lessons_are_injected_into_future_brain_context():
    memory = (RUNTIME / "GeminiGuidanceMemory.kt").read_text(encoding="utf-8")
    chat = (RUNTIME / "GeminiGuidanceChatClient.kt").read_text(encoding="utf-8")
    vision = (RUNTIME / "GeminiVisionFrameProcessor.kt").read_text(encoding="utf-8")
    activity = read("app/src/main/java/com/povertykiller/app/MainActivity.kt")
    dashboard = read("app/src/main/assets/index.html")
    assert '"body_training_lessons"' in memory
    assert "BodyLearningEngine.recentLessons(appContext, 25, \"MT5_UI_TRAINING\")" in memory
    assert "BodyLearningEngine.recentLessons(appContext, 15, \"TRADING_STRATEGY_TRAINING\")" in memory
    assert "BodyLearningEngine.recentLessons(appContext, 10, \"BODY_EYES_HANDS_TRAINING\")" in memory
    assert "recent_gemini_decisions" in memory
    assert "strategyId: String? = null" in (RUNTIME / "BodyLearningEngine.kt").read_text(encoding="utf-8")
    assert "25 MT5-control, 15 trading-strategy and 10 eyes/hands training sections" in chat
    assert "stored Gemini body-training lessons" in vision
    assert "fun recordWorkerLesson(" in memory
    assert "guidanceMemory?.recordWorkerLesson(" in vision
    assert "strategyId = \"GEMINI_VISUAL_DECISION\"" in vision
    assert "VERIFIED_MT5_UI_PROCEDURE" in memory
    assert "startGeminiBodyTraining" in activity
    assert "getGeminiBodyTrainingStatus" in activity
    assert "geminiTrainingButton" in dashboard
    assert "TRAIN GEMINI BODY" in dashboard
    assert "STOP TRAINING" in dashboard
    assert read("dashboard-code/index.html") == read("app/src/main/assets/index.html")


def test_floating_start_stop_pause_capture_without_reopening_permission_activity():
    capture = read("Mt5VisionCaptureService.kt")
    overlay = read("OverlayControlService.kt")
    assert "ACTION_PAUSE" in capture and "ACTION_RESUME" in capture
    assert "private fun pauseCapture()" in capture
    assert "private fun resumeCapture()" in capture
    assert "activeInstance?.projection != null" in capture
    assert "startService(Intent(this, Mt5VisionCaptureService::class.java).setAction(Mt5VisionCaptureService.ACTION_PAUSE))" in overlay
    assert "setAction(Mt5VisionCaptureService.ACTION_RESUME)" in overlay
    assert "stopService(Intent(this, Mt5VisionCaptureService::class.java))" not in overlay


def test_floating_gemini_controls_and_voice_are_wired():
    overlay = read("OverlayControlService.kt")
    voice = read("VoiceConversationService.kt")
    assert "CHAT GEMINI" in overlay
    assert "START ROBOT" in overlay
    assert "CAPTURE NOW" in overlay
    assert "JOURNAL" in overlay
    assert "BUY  TEST" in overlay and "SELL  TEST" in overlay and "CLOSE  TEST" in overlay
    assert "VoiceConversationService" in voice
    assert "geminiChat.send(spoken)" in voice
def test_gemini_automatic_mode_considers_both_directions_without_account_type_gate():
    mode = read("GeminiAutoMode.kt")
    processor = read("GeminiVisionFrameProcessor.kt")
    runner = read("GeminiScreenRobotRunner.kt")
    assert "fun setEnabled(context: Context, value: Boolean)" in mode
    assert "Examine BOTH BUY and SELL opportunities" in processor
    assert "accountMode == \"DEMO\"" not in processor
    assert "automaticTradingMode" in runner
    assert "result.accountMode != \"DEMO\"" not in runner


def test_gemini_order_verification_requires_both_sl_and_tp_when_requested():
    processor = read("GeminiVisionFrameProcessor.kt")
    assert 'expected.optBoolean("require_sl_tp", false)' in processor
    assert "requiredSlTpVisible" in processor
