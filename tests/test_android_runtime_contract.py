"""Regression checks for Gemini agent memory, capture freshness and execution separation."""
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


def source(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


def test_application_wires_gemini_vision_and_screen_robot():
    app = source("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    assert "val gemini = GeminiVisionFrameProcessor(GeminiApiKeyStore(this), GeminiGuidanceMemory(this), RobotExecutionLedger(this))" in app
    assert "vision = gemini" in app
    assert "robot = GeminiScreenRobotRunner(this)" in app
    assert "robot = null" not in app


def test_robot_can_start_waiting_for_mt5_and_accepts_non_chart_mt5_screens():
    status = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeStatus.kt")
    assert "androidBridgeReady && visionProcessorConfigured" in status
    assert "captureActive && robotRunnerConfigured" in status
    assert "chartIdentityVerified && symbol == \"EURUSD\"" in status
    assert 'symbol == "EURUSD"' in status
    assert "screenVerified" in status
    assert "analysisAccepted = accepted && screenVerified" in status
    assert "SUPPORTED_MT5_TIMEFRAMES" in status
    assert all(period in status for period in ("M2", "M3", "M4", "M6", "M10", "M12", "M20", "H2", "H3", "H6", "H8", "H12"))
    assert "normalizedInstrument" in status
    assert "EURUSD" in status
    assert "robotRunnerConfigured" in status
    assert "visionReady" in status
    assert "analysisAccepted" in status


def test_robot_interface_never_accepts_vision_frames():
    host_interface = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeHost.kt")
    robot = source("android-integration/src/main/java/com/povertykiller/runtime/RobotBackgroundService.kt")
    assert "fun onVisionFrame(jpeg: ByteArray" in host_interface
    assert "fun runRobotCycle()" in host_interface
    assert "onVisionFrame" not in robot
    assert "runRobotCycle()" not in robot
    assert "does not poll for commands" in robot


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


def test_gemini_provider_does_not_claim_robot_or_voice_is_connected():
    app = source("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    voice = source("android-integration/src/main/java/com/povertykiller/runtime/VoiceConversationService.kt")
    assert "GeminiVisionFrameProcessor" in app
    assert "robot = GeminiScreenRobotRunner(this)" in app
    assert "robot = null" not in app
    assert "AI brain is not connected yet" in voice

def test_gemini_key_is_encrypted_and_never_embedded_in_source():
    store = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiApiKeyStore.kt")
    processor = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "AndroidKeyStore" in store
    assert "AES/GCM/NoPadding" in store
    assert "x-goog-api-key" in processor
    assert "gemini-3.1-flash-lite" in processor
    assert "apiKey=" not in processor


def test_gemini_is_stateful_and_can_plan_its_next_observation():
    processor = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "sessionHistory" in processor
    assert "MAX_MEMORY_NOTES" in processor
    assert "SESSION MEMORY" in processor
    assert "REQUEST_TIMEFRAME" in processor
    assert "requested_timeframe" in processor
    assert "not a fixed-indicator signal generator" in processor
    assert "visible_order_state" in processor
    assert "next_action" in processor


def test_capture_loop_is_repeated_and_gemini_readiness_expires_if_frames_stop():
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    status = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeStatus.kt")
    assert "requestNextCapture(delayMs: Long)" in capture
    assert "MONITOR_PAUSE_RECHECK_MS" in capture
    assert "SAMPLE_INTERVAL_MS" not in capture
    assert "lastVisionAtEpochMs" in status
    assert "MAX_VISION_AGE_MS" in status
    assert "System.currentTimeMillis() - lastVisionAtEpochMs" in status


def test_robot_execution_requires_visible_demo_and_active_robot_service():
    app = source("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    router = source("android-integration/src/main/java/com/povertykiller/runtime/RobotInstructionRouter.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    service = source("android-integration/src/main/java/com/povertykiller/runtime/RobotBackgroundService.kt")
    assert "robot = GeminiScreenRobotRunner(this)" in app
    assert "robot = null" not in app
    assert "MT5 outcome still requires independent confirmation." in router
    assert "RobotBackgroundService.isRunning()" in runner
    assert 'result.accountMode != "DEMO"' in runner
    assert "RobotLocalObservationEngine.lastObservation(appContext)" in runner
    assert "localObservationFresh" in runner
    assert 'localAccountMode != "DEMO"' in runner
    assert "DEMO NOT VERIFIED" in runner
    assert "This project is DEMO-only." in brain
    assert "Never infer DEMO from a balance or account number." in brain
    assert "fun isRunning(): Boolean = activeInstance?.running == true" in service


def test_gemini_network_work_runs_off_the_capture_sampling_thread():
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    assert "newSingleThreadExecutor" in host
    assert "PK-Gemini-Agent" in host
    assert "visionExecutor.execute" in host
    assert "jpeg.fill(0)" in host
    assert "visionBusy.compareAndSet(false, true)" in host
    assert "requestNextCapture(delayMs: Long)" in capture


def test_gemini_rate_limits_trigger_bounded_backoff_instead_of_request_storm():
    processor = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "status == 429 || status == 503" in processor
    assert "MAX_RATE_LIMIT_BACKOFF_MS = 120_000L" in processor
    assert "nextRequestAllowedAtMs" in processor
    assert "Gemini rate-limit pause" in processor


def test_mt5_foreground_identity_uses_accessibility_and_reads_visible_account_figures():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "val foregroundPackage = Mt5RobotAccessibilityService.activePackage()" in brain
    assert "val trustedMt5Foreground = foregroundPackage == RobotInstructionRouter.MT5_PACKAGE" in brain
    assert "val mt5ScreenVisible = trustedMt5Foreground" in brain
    assert "floating control or activity overlay is visible" in brain
    assert "Read balance, equity, free margin" in brain
    assert "A balance figure alone does not prove DEMO" in brain
    assert "Android package=$foregroundPackage" in brain


def test_gemini_visual_plan_reaches_accessibility_robot_hands():
    app = source("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    hands = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5RobotAccessibilityService.kt")
    assert "GeminiScreenRobotRunner(this)" in app
    assert "VisionResultConsumer" in host and "onVisionResult(result)" in host
    assert "next_action" in brain and "account_mode" in brain
    assert "mt5_screen_visible" in brain and "next_options" in brain
    assert "result.mt5ScreenVerified" in runner
    assert "!result.chartIdentityVerified" not in runner
    assert "RobotInstructionRouter" in runner and "RobotActionType.SWIPE" in runner
    assert "setFocusedText" in hands and "dispatchTap" in hands and "dispatchSwipe" in hands


def test_main_start_button_queues_robot_and_starts_it_after_capture():
    activity = source("app/src/main/java/com/povertykiller/app/MainActivity.kt")
    assert 'putBoolean("robot_start_pending", true)' in activity
    assert "maybeStartPendingRobot()" in activity
    assert "dispatchRuntimeStatus()" in activity
    assert "Robot will start automatically, then open MT5." in activity
    assert 'putBoolean("robot_start_pending", false)' in activity


def test_vision_loss_clears_pending_robot_action():
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert "onVisionUnavailable(reason: String)" in host
    assert "onVisionUnavailable(reason)" in host
    assert "latest = null" in runner



def test_gemini_chooses_any_standard_mt5_timeframe_without_an_m15_lock():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    status = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeStatus.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    periods = ("M1", "M2", "M3", "M4", "M5", "M6", "M10", "M12", "M15", "M20", "M30",
               "H1", "H2", "H3", "H4", "H6", "H8", "H12", "D1", "W1", "MN1")
    assert all(period in brain for period in periods)
    assert all(period in status for period in periods)
    assert "Never assume M15 or any other fixed timeframe" in brain
    assert "choose its chart/timeframe" in capture


def test_gemini_timeout_is_not_failed_after_only_35_seconds():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "READ_TIMEOUT_MS = 90_000" in brain
    assert "SocketTimeoutException" in brain
    assert "no Robot action was authorised" in brain



def test_floating_control_exposes_gemini_robot_activity_monitor():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert "GEMINI + ROBOT ACTIVITY" in overlay
    assert "showActivityMonitor()" in overlay
    assert "if (dx < 0) showActivityMonitor() else showGuidanceChat()" in overlay
    assert "dx < 0" in overlay
    assert "GEMINI  ↔  ROBOT ACTIVITY" in overlay
    assert "refreshMonitorText()" in overlay


def test_gemini_robot_activity_trace_records_real_pipeline_events_without_secrets():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    robot = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    log = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiRobotActivityLog.kt")
    assert "FRAME → GEMINI" in brain
    assert "GEMINI DECISION" in brain
    assert "SCREEN CAPTURE" in capture
    assert "ROBOT ← GEMINI" in robot
    assert "ROBOT ACTION" in robot and "ROBOT RESULT" in robot
    assert "MAX_EVENTS = 120" in log
    assert "apiKey" not in log



def test_activity_monitor_pauses_capture_to_prevent_self_observation():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    assert "activityMonitorVisible = true" in overlay
    assert "activityMonitorVisible = false" in overlay
    assert "isActivityMonitorVisible()" in capture
    assert "Screen reading pauses while this panel is open" in overlay



def test_swipe_right_opens_open_ended_market_conversation_separate_from_robot():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    chat = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceChatClient.kt")
    assert "if (dx < 0) showActivityMonitor() else showGuidanceChat()" in overlay
    assert "MESSAGE GEMINI" in overlay
    assert "SEND TO GEMINI" in overlay
    assert "guidanceExecutor.execute" in overlay
    assert "Talk to me naturally about the market" in overlay
    assert "You are Gemini, the user's conversational trading partner" in chat
    assert "preferred lot size" in chat
    assert "this conversation is not the Robot control channel".lower() in chat.lower()
    assert "systemInstruction" in chat
    assert "RobotInstruction(" not in chat


def test_market_conversation_instructions_reach_the_autonomous_vision_brain():
    chat = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceChatClient.kt")
    memory = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceMemory.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "guidanceMemory.saveNote(clean)" not in chat
    assert "fun approveMindset(instruction: String)" in memory
    assert "fun readApprovedMindset()" in memory
    assert "approved_mindset_version" in memory
    assert "APPROVE AS MINDSET" in source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert "APPROVED SHARED INSTRUCTION ROOM" in brain
    assert "Only the versioned, explicitly user-approved mindset" in brain
    assert "saveLatestMarketContext(marketSnapshot)" in brain


def test_gemini_controls_next_capture_timing_and_robot_actions_are_response_driven():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    assert "next_capture_delay_ms" in brain
    assert "nextCaptureDelayMs = nextCaptureDelayMs" in brain
    assert "robotRunner?.runCycle()" in host
    assert "Mt5VisionCaptureService.requestNextCapture(result.nextCaptureDelayMs)" in host
    assert "then follows the next-observation delay selected by Gemini" in capture
    assert "SAMPLE_INTERVAL_MS" not in capture

def test_robot_command_ledger_persists_deduplication_and_execution_stages():
    ledger = source("android-integration/src/main/java/com/povertykiller/runtime/RobotExecutionLedger.kt")
    router = source("android-integration/src/main/java/com/povertykiller/runtime/RobotInstructionRouter.kt")
    assert "getSharedPreferences(PREFS" in ledger
    assert "commit()" in ledger
    assert "MAX_RECORDS = 128" in ledger
    assert "ledger.hasSeen(instruction.id)" in router
    assert 'instruction.id, "DISPATCHING"' in router
    assert '"AWAITING_FRESH_EVIDENCE"' in router
    assert '"EXPIRED"' in router
    assert '"FAILED"' in router


def test_gemini_command_identity_and_verification_are_tied_to_fresh_screenshots():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    model = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert "command_id" in brain and "verified_command_id" in brain
    assert "execution_verification" in brain
    assert "verifiedCommandId" in model and "executionVerification" in model
    assert "FRESH_EVIDENCE_RECEIVED" in runner
    assert '"VERIFIED" -> "VERIFIED"' in runner
    assert "result.commandId" in runner
    assert "awaiting Gemini verification" in runner
    assert "PENDING ROBOT EXECUTION:" in brain
    assert "$pendingExecution" in brain
    assert 'optString("dispatchDetail").ifBlank' in brain
    assert "readVisibleText(3_000)" in brain
    assert "Supplementary text exposed by this same visible MT5 window" in brain


def test_quota_retry_uses_server_retry_after_and_host_does_not_retry_early():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    assert "Retry-After" in brain
    assert "parseGeminiRetryDelayMs" in brain
    assert "retryAfterMs()" in brain
    assert "processor.retryAfterMs()" in host
    assert "serverCooldown" in host


def test_boss_control_centre_shows_mindset_confidence_and_command_stage():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert "BOSS CONTROL CENTRE" in overlay
    assert "MINDSET v" in overlay
    assert "confidence" in overlay
    assert "commandStage" in overlay

def test_runtime_recovery_uses_bounded_backoff_and_never_replays_commands():
    recovery = source("android-integration/src/main/java/com/povertykiller/runtime/RuntimeRecoveryManager.kt")
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    router = source("android-integration/src/main/java/com/povertykiller/runtime/RobotInstructionRouter.kt")
    assert "MAX_RETRY_MS = 120_000L" in recovery
    assert "serverRetryAfterMs" in recovery
    assert "recordSuccess" in recovery
    assert 'recordFailure("GEMINI")' in host
    assert 'nextRetryDelayMs("CAPTURE")' in capture
    assert 'recordFailure("ACCESSIBILITY")' in router
    assert "DISPATCHING" in router
    assert "no gesture was sent" in router

def test_robot_holds_new_actions_until_previous_command_is_verified():
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert "val unresolved = ledger.latest()" in runner
    assert '"DISPATCHING", "AWAITING_FRESH_EVIDENCE", "FRESH_EVIDENCE_RECEIVED", "UNCERTAIN"' in runner
    assert "No new Robot action dispatched while the previous command remains uncertain." in runner

def test_execution_verification_requires_a_new_frame_after_dispatch():
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert "freshEvidenceForPending" in runner
    assert "result.capturedAtEpochMs > pending.optLong(\"updatedAt\", 0L)" in runner
    assert "result.verifiedCommandId == pending.optString(\"id\")" in runner

def test_stopping_robot_service_prevents_further_screen_actions():
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    service = source("android-integration/src/main/java/com/povertykiller/runtime/RobotBackgroundService.kt")
    assert "Robot is stopped. Start Automatic to allow Robot actions." in runner
    assert "running = false" in service
    assert "if (activeInstance === this) activeInstance = null" in service

def test_instruction_room_saves_only_gemini_proposal_after_explicit_approval():
    chat = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceChatClient.kt")
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert "MINDSET PROPOSAL:" in chat
    assert "This is only a proposal; it is not saved unless the user deliberately approves it" in chat
    assert 'lastGuidanceMessage = if (reply.second) extractMindsetProposal(answer) else ""' in overlay
    assert "guidanceApprove?.isEnabled = lastGuidanceMessage.isNotBlank()" in overlay
    assert "private fun extractMindsetProposal(reply: String): String" in overlay
    assert 'val instruction = lastGuidanceMessage.trim()' in overlay

def test_local_robot_observer_watches_gemini_conditions_without_making_trade_decisions():
    observer = source("android-integration/src/main/java/com/povertykiller/runtime/RobotLocalObservationEngine.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    accessibility = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5RobotAccessibilityService.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    assert "PRICE_ABOVE" in observer and "PRICE_BELOW" in observer
    assert "prices.size == 1" in observer
    assert "triggered" in observer
    assert "watch_conditions" in brain
    assert "RobotLocalObservationEngine.replaceWatchConditions(appContext, result.watchConditions)" in runner
    assert "RobotLocalObservationEngine.shouldSample()" in accessibility
    assert "RobotLocalObservationEngine.observe(applicationContext" in accessibility
    assert "requestImmediateCapture()" in accessibility
    assert "immediateCaptureRequested" in capture
    assert "fun requestImmediateCapture()" in capture

def test_local_watch_conditions_preserve_trigger_state_without_invalid_json_numbers():
    observer = source("android-integration/src/main/java/com/povertykiller/runtime/RobotLocalObservationEngine.kt")
    assert "previousById" in observer
    assert "val unchanged = old != null" in observer
    assert '.put("triggered", unchanged && old?.optBoolean("triggered", false) == true)' in observer
    assert 'if (unchanged && old != null && old.has("observedPrice"))' in observer
    assert 'next.put("observedPrice", old.optDouble("observedPrice"))' in observer

def test_verified_robot_procedure_memory_is_written_only_after_fresh_verified_result():
    memory = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceMemory.kt")
    ledger = source("android-integration/src/main/java/com/povertykiller/runtime/RobotExecutionLedger.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "fun saveVerifiedProcedure(" in memory
    assert "MAX_VERIFIED_PROCEDURES = 30" in memory
    assert "readVerifiedProcedures()" in memory
    assert 'if (stage == "DISPATCHING") detail' in ledger
    assert 'if (verificationStage == "VERIFIED" && result.executionVerificationDetail.isNotBlank())' in runner
    assert "saveVerifiedProcedure(" in runner
    assert "VERIFIED ROBOT PROCEDURE EXPERIENCE" in brain
    assert "Never assume old coordinates still point to the same control." in brain
