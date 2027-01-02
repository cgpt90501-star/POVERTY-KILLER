"""Regression checks for Gemini agent memory, capture freshness and execution separation."""
# Includes owner-selected MT5 symbols, timeframes and account modes.
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


def source(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


def test_application_installs_system_b_with_gemini_worker():
    app = source("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    assert "BodyRuntimeCoordinator.initialize(this)" in app
    assert "GeminiVisionFrameProcessor(keyStore, memory, ledger)" in app
    assert "GeminiScreenRobotRunner(this)" in app
    assert "vision = vision" in app and "robot = robot" in app


def test_robot_can_start_and_accepts_any_user_selected_mt5_chart():
    status = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeStatus.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "androidBridgeReady && captureActive" in status
    assert "Mt5RobotAccessibilityService.isConnected()" in status
    assert "visionProcessorConfigured &&" not in status.split("val canStartAutomatic", 1)[1].split("fun blockers", 1)[0]
    assert "identityMatches = verified" in status
    assert "normalizedInstrument == \"EURUSD\"" not in status
    assert "SUPPORTED_MT5_TIMEFRAMES" not in status
    assert "Analyse the chart and instrument currently selected by the user in MT5" in brain
    assert "EURUSDm or XAUUSDm" in brain
    assert "any timeframe MT5 presents" in brain


def test_robot_interface_keeps_recording_and_local_eyes_separate_from_gemini():
    host_interface = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeHost.kt")
    robot = source("android-integration/src/main/java/com/povertykiller/runtime/RobotBackgroundService.kt")
    assert "fun onVisionFrame(jpeg: ByteArray" in host_interface
    assert "fun runRobotCycle()" in host_interface
    assert "onVisionFrame" not in robot
    assert "runRobotCycle()" not in robot
    assert "does not poll for owner commands" in robot
    assert "BodyScreenRecordingBuffer.latest()" in robot
    assert "BodyScreenTextRecognizer" in robot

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
    assert 'addGridButton(first, "▶  START ROBOT"' in overlay
    assert 'addGridButton(first, "Ⅱ  PAUSE"' in overlay
    assert "startButton" in overlay and "stopButton" in overlay
    assert "state.visionReady" in overlay
    assert "state.robotRunning" in overlay
    assert "AI NOT READY" in overlay
    assert "ROBOT STOPPED" in overlay
    assert "openAppForStart()" in overlay
    assert "stopSession()" in overlay
def test_body_voice_conversation_routes_spoken_messages_to_gemini():
    app = source("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    voice = source("android-integration/src/main/java/com/povertykiller/runtime/VoiceConversationService.kt")
    chat = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceChatClient.kt")
    assert "BodyRuntimeCoordinator.initialize(this)" in app
    assert "GeminiVisionFrameProcessor" in app
    assert "GeminiScreenRobotRunner" in app
    assert "geminiChat.send(spoken)" in voice
    assert "commandExecutor.execute" in voice
    assert "commandExecutor.shutdownNow()" in voice
    assert "GeminiGuidanceChatClient" in voice
    assert "fun saveGuidanceTask(" in source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceMemory.kt")
    assert "ROBOT TASK:" in chat and "EXECUTE_ORDER" in chat
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    assert "Intent(this, VoicePermissionActivity::class.java)" in capture
    assert "Intent(this, VoiceConversationActivity::class.java)" not in capture

def test_gemini_key_is_encrypted_and_never_embedded_in_source():
    store = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiApiKeyStore.kt")
    processor = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    live = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiLiveVideoSession.kt")
    assert "AndroidKeyStore" in store
    assert "AES/GCM/NoPadding" in store
    assert "readApiKey()" in live
    assert "URLEncoder.encode(key" in live
    assert "x-goog-api-key" not in processor + live
    assert "apiKey=" not in processor + live


def test_gemini_is_stateful_and_can_plan_its_next_observation():
    processor = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "sessionHistory" in processor
    assert "MAX_MEMORY_NOTES" in processor
    assert "SESSION MEMORY" in processor
    assert "REQUEST_TIMEFRAME" in processor
    assert "requested_timeframe" in processor
    assert "not a fixed-indicator signal generator" not in processor
    assert "visible_order_state" in processor
    assert "next_action" in processor


def test_robot_recording_is_continuous_and_gemini_readiness_expires_if_stills_stop():
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    status = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeStatus.kt")
    assert "requestNextCapture(delayMs: Long)" in capture
    assert "setOnImageAvailableListener" in capture
    assert "BodyScreenRecordingBuffer.append" in capture
    assert "PANEL_HIDE_SETTLE_MS" in capture
    assert "hidePanelsForCapture()" in capture
    assert "SAMPLE_INTERVAL_MS" not in capture
    assert "lastVisionAtEpochMs" in status
    assert "MAX_VISION_AGE_MS" in status
    assert "System.currentTimeMillis() - lastVisionAtEpochMs" in status

def test_robot_execution_respects_owner_selected_account_and_requires_mt5_foreground():
    app = source("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    router = source("android-integration/src/main/java/com/povertykiller/runtime/RobotInstructionRouter.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    service = source("android-integration/src/main/java/com/povertykiller/runtime/RobotBackgroundService.kt")
    assert "GeminiScreenRobotRunner(this)" in app
    assert "MT5 outcome still requires independent confirmation." in router
    assert "RobotBackgroundService.isRunning()" in runner
    assert "DEMO-ONLY SAFETY GATE" not in runner
    assert "The user selects the MT5 account" not in brain
    assert "account_mode=DEMO" not in brain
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


def test_gemini_live_rate_limits_trigger_bounded_backoff_instead_of_request_storm():
    processor = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    live = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiLiveVideoSession.kt")
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    assert "statusCode == 429 || statusCode == 503" in live
    assert "MAX_RATE_LIMIT_BACKOFF_MS = 120_000L" in live
    assert "nextRequestAllowedAtMs" in live
    assert "Gemini rate-limit pause" in live
    assert "override fun retryAfterMs(): Long = liveSession.retryAfterMs()" in processor
    assert "processor.retryAfterMs()" in host


def test_mt5_foreground_identity_uses_accessibility_and_reads_visible_account_figures():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "val foregroundPackage = Mt5RobotAccessibilityService.visibleMt5Package()" in brain
    assert "val trustedMt5Foreground = foregroundPackage == RobotInstructionRouter.MT5_PACKAGE" in brain
    assert "readVisibleText(" not in brain
    assert "val mt5ScreenVisible = trustedMt5Foreground" in brain
    assert "floating control or activity overlay is visible" in brain
    assert "positively identify the account as DEMO" not in brain
    assert "Android package=$foregroundPackage" in brain


def test_gemini_visual_plan_reaches_accessibility_robot_hands():
    app = source("app/src/main/java/com/povertykiller/app/PovertyKillerApplication.kt")
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    hands = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5RobotAccessibilityService.kt")
    assert "GeminiScreenRobotRunner(this)" in app
    assert "VisionResultConsumer" in host and "onVisionResult(result)" in host
    assert "next_action" in brain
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
    assert "Robot body will start independently" in activity
    assert 'putBoolean("robot_start_pending", false)' in activity


def test_vision_loss_clears_pending_robot_action():
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert "onVisionUnavailable(reason: String)" in host
    assert "onVisionUnavailable(reason)" in host
    assert "latest = null" in runner



def test_gemini_accepts_any_visible_mt5_timeframe_without_allowlist():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    status = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeStatus.kt")
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    assert "Read and respect whatever timeframe is visible" in brain
    assert "timeframe (exact visible timeframe string or empty)" in brain
    assert "SUPPORTED_TIMEFRAMES" not in brain
    assert "SUPPORTED_MT5_TIMEFRAMES" not in status
    assert "SUPPORTED_TIMEFRAMES" not in host
    assert "identityMatches = verified" in status


def test_gemini_live_turn_timeout_is_ninety_seconds_and_does_not_authorise_action():
    live = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiLiveVideoSession.kt")
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    assert "callTimeout(110, TimeUnit.SECONDS)" in live
    assert "Gemini screenshot request failed" in live
    assert "generateContent" in live
    assert "inlineData" in live
    assert "responseMimeType" in live
    assert "PovertyKillerRuntimeStatus.clearVision(message)" in host
    assert "(robotRunner as? VisionResultConsumer)?.onVisionUnavailable(message)" in host



def test_floating_control_exposes_gemini_robot_activity_monitor():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert 'addGridButton(first, "▤  JOURNAL"' in overlay
    assert "showActivityMonitor()" in overlay
    assert "GEMINI  ↔  ROBOT ACTIVITY" in overlay
    assert "refreshMonitorText()" in overlay
    bubble = overlay.split("private inner class BubbleTouch", 1)[1].split("private fun snapBubbleToNearestEdge", 1)[0]
    assert "toggleMenu()" in bubble
    assert "showActivityMonitor()" not in bubble
def test_gemini_and_robot_recording_traces_are_separate_and_secret_free():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    robot = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    log = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiRobotActivityLog.kt")
    assert "FRAME → GEMINI" in brain
    assert "GEMINI DECISION" in brain
    assert "SCREEN CAPTURE" in capture
    assert "ROBOT SCREEN RECORDING" in capture
    assert "ROBOT ← GEMINI" in robot
    assert "ROBOT ACTION" in robot and "ROBOT RESULT" in robot
    assert "MAX_EVENTS = 120" in log
    assert "apiKey" not in log

def test_large_overlay_panels_auto_hide_before_mt5_capture():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    assert "activityMonitorVisible = true" in overlay
    assert "activityMonitorVisible = false" in overlay
    assert "hidePanelsForCapture()" in capture
    assert "PANEL_HIDE_SETTLE_MS" in capture
    assert "panel auto-hides during MT5 capture" in overlay



def test_swipe_right_opens_gemini_boss_chat_with_structured_robot_order_commands():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    chat = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceChatClient.kt")
    assert "override fun onInterceptTouchEvent(event: MotionEvent)" in overlay
    assert "showMenuPage(if (event.x - downX < 0) 1 else 0)" in overlay
    assert 'addGridButton(first, "✦  CHAT GEMINI"' in overlay
    assert "SEND TO GEMINI" in overlay
    assert "guidanceExecutor.execute" in overlay
    assert "GEMINI: I am the boss controller" in overlay
    assert "boss/main controller trader" in chat
    assert "preferred lot size" in chat
    assert "CONVERSATIONAL ROBOT CONTROL" in chat
    assert "ROBOT TASK:" in chat
    assert "captures a fresh" in chat and "visibly verifies" in chat
    assert "systemInstruction" in chat
    assert "guidanceMemory.saveGuidanceTask(instruction, kind)" in chat
def test_market_conversation_instructions_reach_the_autonomous_vision_brain():
    chat = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceChatClient.kt")
    memory = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceMemory.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "guidanceMemory.saveNote(clean)" not in chat
    assert "fun approveMindset(instruction: String)" in memory
    assert "fun readApprovedMindset()" in memory
    assert "approved_mindset_version" in memory
    assert "APPROVE AS MINDSET" in source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert "fun saveGuidanceTask(" in memory
    assert "fun readPendingGuidanceTask()" in memory
    assert "fun clearGuidanceTask(taskId: String)" in memory
    assert "guidanceMemory.saveGuidanceTask(instruction, kind)" in chat
    assert "Mt5VisionCaptureService.requestImmediateCapture()" in chat
    assert "ACTIVE USER-AUTHORIZED GEMINI CHAT TASK" in brain
    assert "guidance_task_status" in brain
    assert "clearGuidanceTask(activeGuidanceTask.id)" in brain
    assert "APPROVED SHARED INSTRUCTION ROOM" in brain
    assert "The exact owner_instruction_verbatim field in BOSS STATE" in brain
    assert "The approved mindset is the" in brain
    assert "The active user-authorized chat task above is a separate" in brain
    assert "short-lived screen/monitoring request" in brain
    assert "saveLatestMarketContext(marketSnapshot)" in brain


def test_robot_owns_live_video_observation_timing_not_gemini_response():
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    assert "requestNextCapture(result.nextCaptureDelayMs)" in host
    assert "GEMINI_OBSERVATION_INTERVAL_MS" not in host
    assert "pendingObservationRequested" in host
    assert "MAX_GEMINI_OBSERVATION_DELAY_MS = 300_000L" in capture
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "next_capture_delay_ms (integer 1000..300000" in brain
    assert "Choose next_capture_delay_ms adaptively" in brain
    assert "Use the Robot's local event filter sparingly" in brain
    assert "Do not create watches for every small price movement" in brain
    assert "Keep a stable id for each unchanged condition" in brain
    assert "Keep the delay between 1000 and 300000 milliseconds" in brain
    assert "Keep the delay between 1000 and 120000 milliseconds" not in brain
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert "if (result.analysisAccepted)" in runner
    assert "RobotLocalObservationEngine.replaceGeminiWatchConditions(appContext, result.watchConditions)" in runner
    coordinator = source("android-integration/src/main/java/com/povertykiller/runtime/BodyRuntimeCoordinator.kt")
    assert "RobotLocalObservationEngine.observe(context, packageName, visibleText)" in coordinator
    assert "Mt5VisionCaptureService.requestImmediateCapture()" in coordinator
    assert "one timestamped JPEG screenshot" in capture
    live = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiLiveVideoSession.kt")
    assert "generateContent" in live
    assert "realtimeInput" not in live
    assert "Robot recording is independent of Gemini response timing" in capture
    assert "Robot recording is independent of Gemini response timing" in capture
    assert "setOnImageAvailableListener" in capture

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


def test_gemini_live_quota_retry_uses_handshake_retry_after_and_host_cooldown():
    live = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiLiveVideoSession.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    assert 'response?.header("Retry-After")' in live
    assert "RETRY_DELAY_PATTERN" in live
    assert "retryAfterMs(): Long" in live
    assert "override fun retryAfterMs(): Long = liveSession.retryAfterMs()" in brain
    assert "processor.retryAfterMs()" in host
    assert "serverCooldown" in host


def test_boss_control_centre_shows_mindset_confidence_and_command_stage():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert "POVERTY KILLER REMOTE" in overlay
    assert "MINDSET v" in overlay
    assert "confidence" in overlay
    assert "commandStage" in overlay
def test_runtime_recovery_uses_bounded_backoff_for_recording_and_never_replays_commands():
    recovery = source("android-integration/src/main/java/com/povertykiller/runtime/RuntimeRecoveryManager.kt")
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    router = source("android-integration/src/main/java/com/povertykiller/runtime/RobotInstructionRouter.kt")
    assert "MAX_RETRY_MS = 120_000L" in recovery
    assert "serverRetryAfterMs" in recovery
    assert "recordSuccess" in recovery
    assert 'recordFailure("GEMINI")' in host
    assert 'recordFailure("ROBOT_RECORDING")' in capture
    assert 'nextRetryDelayMs("ROBOT_RECORDING")' in capture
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

def test_local_price_watcher_is_symbol_agnostic_and_never_blocks_gemini():
    observer = source("android-integration/src/main/java/com/povertykiller/runtime/RobotLocalObservationEngine.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    accessibility = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5RobotAccessibilityService.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    assert "PRICE_ABOVE" in observer and "PRICE_BELOW" in observer
    assert "explicitPrices.singleOrNull()" in observer
    assert "bidValues.size == 1 && askValues.isEmpty()" in observer
    assert "askValues.size == 1 && bidValues.isEmpty()" in observer
    assert "LOCAL_WATCHDOG_INTERVAL_MS" in accessibility
    assert "can_execute_orders" in observer
    assert "pnlValues.singleOrNull()" in observer
    assert "spreadValues.singleOrNull()" in observer
    assert "hasActiveWatchConditions(applicationContext)" in accessibility
    assert "EURUSD" not in observer
    assert "condition.value > 0.0" in observer
    assert "visible MT5 text and the selected chart" in brain
    assert "SPREAD_ABOVE" in brain and "TIME_AT" in brain
    assert "RobotLocalObservationEngine.replaceGeminiWatchConditions(appContext, result.watchConditions)" in runner
    assert "RobotLocalObservationEngine.shouldSample()" in accessibility
    assert "RobotLocalObservationEngine.observe(applicationContext" in accessibility
    assert "requestImmediateCapture()" in accessibility
    assert "immediateCaptureRequested" in capture
    assert "fun requestImmediateCapture()" in capture


def test_local_watch_conditions_preserve_trigger_state_without_invalid_json_numbers():
    observer = source("android-integration/src/main/java/com/povertykiller/runtime/RobotLocalObservationEngine.kt")
    assert "previousById" in observer
    assert "val unchanged = old != null" in observer
    assert 'val preserveTriggered = unchanged && condition.type != "CANDLE_CLOSE"' in observer
    assert '.put("triggered", preserveTriggered)' in observer
    assert 'if (unchanged && condition.type != "CANDLE_CLOSE" && old != null && old.has("observedPrice"))' in observer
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



def test_gemini_chat_can_queue_clear_and_wake_robot_tasks_without_direct_gestures():
    chat = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceChatClient.kt")
    memory = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceMemory.kt")
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert '"kind":"MT5_CONTROL"' in chat
    assert '"kind":"CLEAR"' in chat
    assert 'when (kind)' in chat
    assert 'guidanceMemory.saveGuidanceTask(instruction, kind)' in chat
    assert 'guidanceMemory.clearGuidanceTask(active.id)' in chat
    assert 'Mt5VisionCaptureService.requestImmediateCapture()' in chat
    assert 'NO ACTIVE ROBOT TASK TO CANCEL.' in chat
    assert 'ROBOT TASK:' in chat
    assert 'private fun extractMindsetProposal(reply: String)' in overlay
    assert 'fun saveGuidanceTask(' in memory
    assert 'fun readPendingGuidanceTask()' in memory


def test_chat_tasks_are_executed_only_from_fresh_screenshot_guidance_and_verified_completion():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    router = source("android-integration/src/main/java/com/povertykiller/runtime/RobotInstructionRouter.kt")
    assert 'ACTIVE USER-AUTHORIZED GEMINI CHAT TASK' in brain
    assert 'Do not guess coordinates' in brain
    assert 'guidance_task_status (ACTIVE,COMPLETED,NEEDS_USER,NOT_APPLICABLE)' in brain
    assert 'guidanceTaskStatus == "COMPLETED"' in brain
    assert 'guidanceTaskId == activeGuidanceTask.id' in brain
    assert 'guidanceMemory?.clearGuidanceTask(activeGuidanceTask.id)' in brain
    assert 'guidance_task_evidence' in brain
    assert 'activeGuidanceTask.kind in setOf("MT5_CONTROL", "EXECUTE_ORDER")' in brain
    assert 'robotAction == "WAIT"' in brain
    assert 'executionVerification == "VERIFIED"' in brain
    assert 'MONITORING TASK RETAINED' in brain
    assert 'RobotBackgroundService.isRunning()' in runner
    assert 'RobotInstructionRouter.MT5_PACKAGE' in runner
    assert 'MAX_INSTRUCTION_AGE_MS' in router
    assert 'ledger.hasSeen(instruction.id)' in router


def test_owner_authorized_order_tasks_require_visual_ticket_and_execution_verification():
    chat = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceChatClient.kt")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert '"kind":"EXECUTE_ORDER"' in chat
    assert 'action in setOf("BUY", "SELL", "CLOSE", "MODIFY")' in chat
    assert 'functionDeclarations' in chat
    assert 'optJSONObject("functionCall")' in chat
    assert 'No Robot action requested.' in chat
    assert 'toolConfig' in chat and 'functionCallingConfig' in chat
    for tool_name in ('execute_order', 'set_watch', 'set_next_wake', 'capture_again', 'update_mindset', 'ask_user', 'wait', 'tap', 'swipe', 'type_text'):
        assert f'"name", "{tool_name}"' in chat
    assert 'It does not bypass ticket' in brain
    assert 'For MONITORING tasks whose instruction is a JSON watch object' in brain
    assert 'For MT5_CONTROL tasks whose instruction is JSON' in brain
    assert 'independent visual' in brain
    assert 'val orderEvidenceMatches = expectedOrder?.let' in brain
    assert 'verifiedAction == expectedAction' in brain
    assert 'verifiedSymbol.equals(expectedSymbol, ignoreCase = true)' in brain
    assert 'executionVerification != "VERIFIED" || orderEvidenceMatches' in brain
    assert 'verified_action (BUY,SELL,CLOSE,MODIFY or empty)' in brain
    assert 'APPROVE AS MINDSET' in chat
    assert 'CLOSE needs a visible position ticket or explicit position volume.' in chat
    assert 'MODIFY needs at least one explicit new SL or TP value.' in chat
    assert 'owner_instruction_verbatim in BOSS STATE as the highest operating authority' in chat
    memory = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceMemory.kt")
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert 'fun saveOwnerInstruction(instruction: String)' in memory
    assert 'readOwnerInstruction()' in memory
    assert 'owner_instruction_verbatim' in memory
    assert 'showOwnerInstructionEditor()' in overlay
    assert 'saveOwnerInstruction(exact)' in overlay
    assert 'service.ownerPopup?.isShowing == true' in overlay
    assert 'service.ownerPopup?.dismiss()' in overlay
    assert 'The exact owner_instruction_verbatim field in BOSS STATE' in brain


def test_active_chat_task_can_authorize_chart_timeframe_changes_without_being_overridden_by_default_guidance():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "active user-authorized chat task" in brain
    assert "Without an active user-authorized chat task, suggestions" in brain
    assert "short-lived screen/monitoring" in brain
    assert "guidanceTaskContext" in brain
    assert "expiresAtEpochMs" in brain
    assert "remain ACTIVE until the user cancels or replaces it" in brain


def test_typed_gemini_history_remains_separate_from_local_body_voice():
    memory = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceMemory.kt")
    chat = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceChatClient.kt")
    voice = source("android-integration/src/main/java/com/povertykiller/runtime/VoiceConversationService.kt")
    assert "fun readConversationHistory()" in memory
    assert "fun appendConversationTurn(role: String, text: String)" in memory
    assert "KEY_CONVERSATION_HISTORY" in memory
    assert "MAX_CONVERSATION_TURNS = 8" in memory
    assert "guidanceMemory.readConversationHistory()" in chat
    assert 'guidanceMemory.appendConversationTurn("user", clean)' in chat
    assert 'guidanceMemory.appendConversationTurn("model", displayAnswer)' in chat
    assert "CONVERSATION_LOCK" in chat
    assert "geminiChat.send(spoken)" in voice
    assert "GeminiGuidanceChatClient" in voice

def test_gemini_response_cannot_execute_or_complete_tasks_from_a_frame_that_turned_stale():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "val frameStillFresh = (System.currentTimeMillis() - capturedAtEpochMs) in 0L..MAX_FRAME_AGE_MS" in brain
    assert "mt5ScreenVisible && frameStillFresh && decisionOk" in brain
    assert "screenshot became stale while Gemini was analysing it" in brain

def test_one_time_guidance_task_requires_explicit_completed_status_before_clearing():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    completion_gate = brain.split("val taskCompletionEvidenceOk =", 1)[1].split("if (guidanceTaskStatus ==", 1)[0]
    assert 'guidanceTaskStatus == "COMPLETED"' in completion_gate
    assert 'guidanceTaskEvidence.isNotBlank()' in completion_gate
    assert 'robotAction == "WAIT"' in completion_gate



def test_dashboard_connects_and_starts_system_b_without_gemini_credentials():
    activity = source("app/src/main/java/com/povertykiller/app/MainActivity.kt")
    status = source("android-integration/src/main/java/com/povertykiller/runtime/PovertyKillerRuntimeStatus.kt")
    connect = activity.split("fun connectEverything(): String", 1)[1].split("fun startAutomatic(): String", 1)[0]
    start = activity.split("fun startAutomatic(): String", 1)[1].split("fun stopAutomatic(): String", 1)[0]
    assert "geminiKeyStore.hasKey()" not in connect
    assert "visionProcessorConfigured" not in connect
    assert "Mt5RobotAccessibilityService.isConnected()" in connect
    assert "fun startAutomatic(): String = startSession()" in activity
    assert "no trading orders are enabled in this body-only phase" not in start
    assert "robotRunnerConfigured" not in status.split("val canStartAutomatic", 1)[1].split("fun blockers", 1)[0]


def test_gemini_decision_and_watch_conditions_reach_robot_runtime():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert 'parsed.optString("decision", "WAIT").trim().uppercase()' in brain
    assert 'takeIf { it in setOf("BUY", "SELL", "WAIT") } ?: "WAIT"' in brain
    assert 'parsed.optJSONArray("watch_conditions")' in brain
    assert "minOf(rawConditions.length(), 8)" in brain
    assert 'RobotWatchCondition(' in brain
    assert 'watchConditions = if (accepted) watchConditions else emptyList()' in brain
    assert 'if (result.analysisAccepted)' in runner
    assert 'requestedCaptureDelayMs.coerceIn(1_000L, 300_000L)' in brain


def test_floating_remote_exposes_guarded_single_action_mt5_tests():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert "queueOverlayTestAction(\"BUY\")" in overlay
    assert "queueOverlayTestAction(\"SELL\")" in overlay
    assert "queueOverlayTestAction(\"CLOSE\")" in overlay
    assert "saveGuidanceTask(payload.toString(), \"EXECUTE_ORDER\"" in overlay
    assert "state.visionReady" in overlay
    assert "Mt5RobotAccessibilityService.activePackage() != RobotInstructionRouter.MT5_PACKAGE" in overlay
    assert "One visible action per fresh screenshot" in overlay
    assert "A gesture is not proof" in overlay
def test_robot_can_use_all_relevant_mt5_screens_for_buy_sell_sl_tp_and_close():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    lesson = source("docs/MT5-CHART-ONLY-ROBOT-LESSON.md")
    for phrase in (
        "FULL MT5 ANDROID ROBOT LESSON",
        "not limited",
        "Quotes, Chart, Trade/Positions",
        "BUY: SL below entry and TP above entry",
        "SELL: SL above entry",
        "TP below entry",
        "configured volume",
        "A gesture is not proof",
    ):
        assert phrase in brain
    for phrase in (
        "FULL MT5 ANDROID ROBOT LESSON",
        "not restricted to the chart screen",
        "Quotes, Chart, Trade/Positions",
        "BUY: SL below entry and TP above entry",
        "SELL: SL above entry and TP below entry",
        "configured volume",
        "A gesture is not proof",
    ):
        assert phrase in lesson
    assert "Do not navigate to Quotes" not in brain
    assert "do not switch tabs as a workaround" not in brain


def test_robot_is_taught_to_use_existing_mt5_ema_and_rsi_without_reconfiguring_chart():
    lesson = source("docs/MT5-EMA-RSI-ROBOT-LESSON.md")
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "Never assume yellow means EMA 50 or white means EMA 200" in lesson
    assert "BUY setup" in lesson and "SELL setup" in lesson
    assert "RSI repeatedly crosses 50" in lesson
    assert "completed bullish candle" in lesson and "completed bearish candle" in lesson
    assert "EMA + RSI OWNER-CHART TRADING LESSON" in brain
    assert "never assume yellow/white identifies a period" in brain
    assert "One action per fresh screenshot" in brain


def test_optional_robot_trading_modes_are_independent_and_off_by_default():
    modes = source("android-integration/src/main/java/com/povertykiller/runtime/BodyTradingModes.kt")
    activity = source("app/src/main/java/com/povertykiller/app/MainActivity.kt")
    dashboard = source("app/src/main/assets/index.html")
    coordinator = source("android-integration/src/main/java/com/povertykiller/runtime/BodyRuntimeCoordinator.kt")
    assert "scalpingEnabled = prefs.getBoolean(KEY_SCALPING, false)" in modes
    assert "professionalEnabled = prefs.getBoolean(KEY_PROFESSIONAL, false)" in modes
    assert "val usesExistingRobotBehaviour: Boolean get() = selected.isEmpty()" in modes
    assert "fun setBodyTradingMode(mode: String, enabled: Boolean)" in activity
    assert "fun getBodyTradingModes()" in activity
    assert 'id="scalpingModeButton"' in dashboard
    assert 'id="professionalModeButton"' in dashboard
    assert "toggleTradingMode('scalping')" in dashboard
    assert "toggleTradingMode('professional')" in dashboard
    assert "These switches are for the Robot only" in dashboard
    assert "does not start/stop the Robot" in modes
    assert "Optional Robot trading modes:" in coordinator


def test_optional_robot_mode_profiles_cover_scalping_gold_and_professional_rules():
    modes = source("android-integration/src/main/java/com/povertykiller/runtime/BodyTradingModes.kt")
    lesson = source("docs/ROBOT-OPTIONAL-TRADING-MODES.md")
    for phrase in ("XAUUSD", "M1", "M5", "M15", "EMA 20/50", "RSI 14", "tick size", "tick value"):
        assert phrase in modes
    for phrase in ("H4", "H1", "M15", "EMA 50/200", "five-completed-candle", "conflict", "WAIT"):
        assert phrase in lesson


def test_combined_optional_modes_do_not_create_conflicting_orders():
    modes = source("android-integration/src/main/java/com/povertykiller/runtime/BodyTradingModes.kt")
    assert 'scalp == pro && scalp != "WAIT" -> scalp' in modes
    assert 'else -> "WAIT"' in modes
    assert "Combined mode never creates duplicate orders" in modes
    assert "No order is authorised by this class" in modes


def test_local_strategy_evaluator_supports_verified_fx_pairs_and_symbol_specific_contracts():
    evaluator = source("android-integration/src/main/java/com/povertykiller/runtime/BodyStrategyEvaluator.kt")
    instruments = source("android-integration/src/main/java/com/povertykiller/runtime/BodyInstrumentRules.kt")
    assert "BodyInstrumentRules.pipSize(input.symbol, input.instrumentSpec)" in evaluator
    assert "OWNER_MULTI_ASSET_V1" in evaluator
    assert "EURUSD" not in evaluator
    assert '"JPY"' in instruments
    assert "isForexPair" in instruments
    assert "tickSize" in evaluator and "tickValue" in evaluator and "contractSize" in evaluator
    assert "Instrument price specification is missing or unsupported" in evaluator


def test_robot_scalping_and_professional_modes_reach_local_strategy_engine():
    engine = source("android-integration/src/main/java/com/povertykiller/runtime/BodyTradingEngine.kt")
    evaluator = source("android-integration/src/main/java/com/povertykiller/runtime/BodyStrategyEvaluator.kt")
    coordinator = source("android-integration/src/main/java/com/povertykiller/runtime/BodyRuntimeCoordinator.kt")
    assert "fun assessScalping" in engine
    assert "input.m1" in engine and "input.m5" in engine and "input.m15" in engine
    assert "BodyStrategyEvaluator.assess(evidence)" in engine
    assert "Both selected modes must independently agree" in engine
    assert "BodyTradingEngine.assess(context, evidence)" in coordinator
    assert "executionAuthorized = true" in engine
    assert "val m1: List<BodyCandle> = emptyList()" in evaluator
    assert "val m5: List<BodyCandle> = emptyList()" in evaluator


def test_combined_robot_modes_require_same_non_wait_direction():
    engine = source("android-integration/src/main/java/com/povertykiller/runtime/BodyTradingEngine.kt")
    assert 'scalp.decision == professional.decision && scalp.decision != "WAIT"' in engine
    assert 'else "WAIT"' in engine
    assert "executionAuthorized = true" in engine


def test_robot_risk_gate_uses_broker_tick_value_account_equity_and_existing_mt5_volume():
    evaluator = source("android-integration/src/main/java/com/povertykiller/runtime/BodyStrategyEvaluator.kt")
    engine = source("android-integration/src/main/java/com/povertykiller/runtime/BodyTradingEngine.kt")
    risk = source("android-integration/src/main/java/com/povertykiller/runtime/BodyRiskCalculator.kt")
    assert "val accountEquity: Double = Double.NaN" in evaluator
    assert "val configuredVolume: Double = Double.NaN" in evaluator
    assert "spec.tickSize" in risk and "spec.tickValue" in risk
    assert "input.configuredVolume" in risk and "input.accountEquity" in risk
    assert "riskPercent(input, stopPips)" in evaluator
    assert "riskPercent(input, stop)" in engine
    assert "executionAuthorized = true" in engine


def test_both_optional_robot_modes_block_when_either_strategy_waits_or_disagrees():
    modes = source("android-integration/src/main/java/com/povertykiller/runtime/BodyTradingModes.kt")
    engine = source("android-integration/src/main/java/com/povertykiller/runtime/BodyTradingEngine.kt")
    assert 'scalp == pro && scalp != "WAIT"' in modes
    assert 'scalp.decision == professional.decision && scalp.decision != "WAIT"' in engine
    assert "else -> \"WAIT\"" in modes
    assert "else \"WAIT\"" in engine



def test_floating_oval_reports_live_window_state_and_cleans_every_overlay_on_shutdown():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    activity = source("app/src/main/java/com/povertykiller/app/MainActivity.kt")
    assert "fun isRunning(): Boolean" in overlay
    assert "@Volatile private var overlayAttached = false" in overlay
    assert "@JvmStatic fun isRunning(): Boolean = overlayAttached" in overlay
    assert "overlayAttached = true" in overlay
    assert "overlayAttached = false" in overlay
    assert 'put("serviceRunning", running)' in activity
    assert 'put("enabled", requested && allowed && running)' in activity
    destroy = overlay.split("override fun onDestroy()", 1)[1].split("override fun onBind", 1)[0]
    for popup in ("monitorPopup", "guidancePopup", "ownerPopup", "demoTestPopup", "popup"):
        assert f"{popup}?.dismiss()" in destroy
        assert f"{popup} = null" in destroy
    assert "removeViewImmediate(view)" in destroy
    assert "activityMonitorVisible = false" in destroy


def test_floating_oval_start_failure_clears_saved_enabled_state():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    activity = source("app/src/main/java/com/povertykiller/app/MainActivity.kt")
    assert 'putBoolean("overlay_enabled", false)' in overlay
    assert 'prefs.edit().putBoolean("overlay_enabled", false)' in activity
    assert "bubble?.isAttachedToWindow == true" in overlay



def test_floating_oval_recovers_detached_window_and_dismisses_menu_outside_its_bounds():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    show = overlay.split("private fun showBubble()", 1)[1].split("private inner class BubbleTouch", 1)[0]
    assert "if (bubble?.isAttachedToWindow == true) return" in show
    assert "removeViewImmediate(stale)" in show
    start = overlay.split("override fun onStartCommand", 1)[1].split("override fun onDestroy", 1)[0]
    assert "if (bubble?.isAttachedToWindow != true)" in start
    assert "showBubble()" in start
    assert "return START_NOT_STICKY" in start
    menu = overlay.split("val scroll = ScrollView(this)", 1)[1].split("popup = window", 1)[0]
    assert "isOutsideTouchable = true" in menu
    assert "isFocusable = true" in menu



def test_floating_overlay_uses_foreground_service_and_touchable_focusable_control_panels():
    activity = source("app/src/main/java/com/povertykiller/app/MainActivity.kt")
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert "startForegroundService(serviceIntent)" in activity
    assert "startOverlayControlService()" in activity
    assert "if (!com.povertykiller.runtime.OverlayControlService.isRunning()) {" in activity
    assert "chip.setOnTouchListener(BubbleTouch())" in overlay
    assert "MotionEvent.ACTION_UP ->" in overlay
    assert "toggleMenu()" in overlay
    assert "view.performClick()" in overlay
    assert "isFocusable = true" in overlay
    assert "isTouchable = true" in overlay
    assert "setOnDismissListener" in overlay


def test_assistive_touch_remote_has_two_pages_and_real_action_wiring():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    for label in ("START ROBOT", "PAUSE", "CAPTURE NOW", "CHAT GEMINI", "JOURNAL", "MORE", "BOSS STATE", "BUY  TEST", "SELL  TEST", "CLOSE  TEST", "SETTINGS", "BACK"):
        assert label in overlay
    assert "menuPageOne = first" in overlay and "menuPageTwo = second" in overlay
    assert 'menuPageIndicator?.text = if (selected == 0) "●   ○" else "○   ●"' in overlay
    assert "setOnDismissListener" in overlay
    assert "queueOverlayTestAction(action: String)" in overlay
    assert 'saveGuidanceTask(payload.toString(), "EXECUTE_ORDER"' in overlay
    assert "Mt5VisionCaptureService.requestImmediateCapture()" in overlay
    assert 'GeminiRobotActivityLog.record("OUT", "REMOTE TEST $action QUEUED"' in overlay
def test_floating_oval_drag_is_accessible_snaps_to_edge_and_reports_window_failures():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    touch = overlay.split("private inner class BubbleTouch", 1)[1].split("private fun toggleMenu", 1)[0]
    assert "isClickable = true" in overlay
    assert "view.performClick()" in touch
    assert "wm?.updateViewLayout(view, params)" in touch
    assert "Floating control drag update failed" in touch
    assert "snapBubbleToNearestEdge(view, params)" in touch
    assert "ValueAnimator.ofInt" in overlay
    assert 'putInt("overlay_x", params.x)' in overlay


def test_floating_control_centre_is_scrollable_and_window_failure_is_visible():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    menu = overlay.split("private fun toggleMenu", 1)[1].split("private fun updateMenuState", 1)[0]
    assert "val scroll = ScrollView(this)" in menu
    assert "isVerticalScrollBarEnabled = true" in menu
    assert "window.showAtLocation(anchorView" in menu
    assert "if (!window.isShowing)" in menu
    assert "Unable to show floating control centre" in menu
    assert "Control centre could not open:" in menu
def test_every_floating_panel_uses_safe_overlay_window_attachment_and_owner_panel_scrolls():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert "private fun showPopupSafely(" in overlay
    assert "anchor == null || !anchor.isAttachedToWindow" in overlay
    assert "if (!window.isShowing)" in overlay
    assert "Unable to show $panelName overlay panel" in overlay
    assert 'showPopupSafely(window, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(42), "Activity monitor")' in overlay
    assert 'showPopupSafely(window, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(42), "Owner instruction")' in overlay
    assert 'showPopupSafely(window, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(42), "Gemini conversation")' in overlay
    owner = overlay.split("private fun showOwnerInstructionEditor", 1)[1].split("private fun showGuidanceChat", 1)[0]
    assert "val ownerScroll = ScrollView(this)" in owner
    assert "PopupWindow(ownerScroll" in owner


def test_floating_start_stop_are_pause_resume_and_keep_robot_service_alive():
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    robot = source("android-integration/src/main/java/com/povertykiller/runtime/RobotBackgroundService.kt")
    stop = overlay.split("private fun stopSession()", 1)[1].split("private fun startScreenSession()", 1)[0]
    start = overlay.split("private fun startScreenSession()", 1)[1].split("private fun startRobotGeminiSession()", 1)[0]
    assert "ACTION_PAUSE" in stop
    assert "stopService(Intent(this, RobotBackgroundService::class.java))" not in stop
    assert "ACTION_PAUSE" in stop and "ACTION_RESUME" in start
    assert "ACTION_PAUSE ->" in robot and "ACTION_RESUME, ACTION_START, null ->" in robot
    pause = robot.split("private fun pauseSafely()", 1)[1].split("private fun resumeSafely()", 1)[0]
    assert "running = false" in pause
    assert "stopSelf()" not in pause
    assert "stopForeground(" not in pause
    resume = robot.split("private fun resumeSafely()", 1)[1].split("private fun acquireBoundedWakeLock()", 1)[0]
    assert "running = true" in resume
    assert "handler?.post(bodyObserver)" in resume


def test_test_trading_timeout_requests_verified_close_instead_of_manual_cleanup():
    engine = source("android-integration/src/main/java/com/povertykiller/runtime/DemoTradingTestEngine.kt")
    assert '"BUY_TIMEOUT_CLOSE"' in engine and '"SELL_TIMEOUT_CLOSE"' in engine
    assert 'queue(app, "CLOSE", false' in engine
    assert "Verify the matching position is CLOSED from a fresh MT5 screenshot" in engine
    assert '"TEST_TIMEOUT_CLEANED"' in engine
    assert "close any remaining test position manually" not in engine

def test_robot_pause_cancels_wake_lock_refresh_and_resume_rearms_only_while_running():
    robot = source("android-integration/src/main/java/com/povertykiller/runtime/RobotBackgroundService.kt")
    refresh = robot.split("private val wakeLockRefresh", 1)[1].split("private val bodyObserver", 1)[0]
    pause = robot.split("private fun pauseSafely()", 1)[1].split("private fun resumeSafely()", 1)[0]
    acquire = robot.split("private fun acquireBoundedWakeLock()", 1)[1].split("private fun startAsForeground()", 1)[0]
    assert "if (stopping || !running) return" in refresh
    assert "if (!stopping && running)" in refresh
    assert "handler?.removeCallbacks(wakeLockRefresh)" in pause
    assert "handler?.removeCallbacks(wakeLockRefresh)" in acquire
    assert "handler?.postDelayed(wakeLockRefresh, WAKELOCK_REFRESH_MS / 2)" in acquire

def test_robot_background_ocr_obeys_one_second_local_sampling_limit():
    robot = source("android-integration/src/main/java/com/povertykiller/runtime/RobotBackgroundService.kt")
    observer = robot.split("private val bodyObserver", 1)[1].split("override fun onCreate()", 1)[0]
    assert "LOCAL_OCR_INTERVAL_MS = 1_000L" in robot
    assert "System.currentTimeMillis() - lastOcrAtMs >= LOCAL_OCR_INTERVAL_MS" in observer
    assert "lastOcrAtMs = System.currentTimeMillis()" in observer
    assert "BODY_OBSERVER_INTERVAL_MS = 200L" in robot
    # Accessibility text sampling has its own independent one-second clock;
    # OCR must not share that clock or it can be starved by the accessibility watchdog.
    accessibility = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5RobotAccessibilityService.kt")
    assert "RobotLocalObservationEngine.shouldSample()" in accessibility


def test_floating_overlay_permission_start_enables_gemini_automatic_mode():
    permission_flow = source("android-integration/src/main/java/com/povertykiller/runtime/ProjectionPermissionActivity.kt")
    assert "GeminiAutoMode.setEnabled(this, true)" in permission_flow
    assert permission_flow.index("GeminiAutoMode.setEnabled(this, true)") < permission_flow.index("startForegroundService(serviceIntent)")
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/OverlayControlService.kt")
    assert "private fun openAppForStart()" in overlay
    assert "ProjectionPermissionActivity::class.java" in overlay

def test_floating_overlay_consent_path_checks_accessibility_and_cleans_up_failed_start():
    flow = source("android-integration/src/main/java/com/povertykiller/runtime/ProjectionPermissionActivity.kt")
    assert "if (!Mt5RobotAccessibilityService.isEnabled(this))" in flow
    assert "Settings.ACTION_ACCESSIBILITY_SETTINGS" in flow
    assert "GeminiAutoMode.setEnabled(this, true)" in flow
    assert "GeminiAutoMode.setEnabled(this, false)" in flow
    assert "stopService(Intent(this, Mt5VisionCaptureService::class.java))" in flow
    assert "stopService(Intent(this, RobotBackgroundService::class.java))" in flow

def test_gemini_chat_and_mt5_vision_use_separate_text_and_screenshot_models():
    vision = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    session = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiLiveVideoSession.kt")
    chat = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceChatClient.kt")
    assert 'const val MODEL = "gemini-3.8-flash"' in vision
    assert 'private const val MODEL = "gemini-3.5-flash-lite"' in chat
    assert "fun testConnection(): String" in vision
    assert "BodyScreenRecordingBuffer.latest()" in vision
    assert "generateContent" in session
    assert "inlineData" in session
    assert "realtimeInput" not in session
    chat_request = chat.split('val body = JSONObject()', 1)[1].split('val connection = URL', 1)[0]
    assert '"temperature"' not in chat_request
    assert '"maxOutputTokens"' in chat_request

def test_mt5_action_router_uses_live_accessibility_window_not_stale_package_event():
    accessibility = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5RobotAccessibilityService.kt")
    router = source("android-integration/src/main/java/com/povertykiller/runtime/RobotInstructionRouter.kt")
    active_package = accessibility.split("fun activePackage(): String", 1)[1].split("fun visibleMt5Package", 1)[0]
    visible_mt5 = accessibility.split("fun visibleMt5Package(): String", 1)[1].split("fun readVisibleText", 1)[0]
    assert "service.rootInActiveWindow" in active_package
    assert "service.windows" in visible_mt5
    assert "AccessibilityWindowInfo.TYPE_APPLICATION" in visible_mt5
    assert 'Mt5RobotAccessibilityService.activePackage() != instruction.targetPackage' in router
    assert 'return ""' in active_package


def test_local_strategy_assessment_is_recorded_without_extra_runner_veto():
    coordinator = source("android-integration/src/main/java/com/povertykiller/runtime/BodyRuntimeCoordinator.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert "latestAssessment = assessment" in coordinator
    assert "latestAssessmentSymbol = evidence.symbol.trim().uppercase()" in coordinator
    assert "MAX_EXECUTION_ASSESSMENT_AGE_MS = 30_000L" in coordinator
    assert "assessment.executionAuthorized" in coordinator
    assert "BodyRuntimeCoordinator.localExecutionApproval(" not in runner
    assert '"LOCAL STRATEGY VETO"' not in runner


def test_entry_paths_do_not_add_unrequested_demo_account_gate():
    evaluator = source("android-integration/src/main/java/com/povertykiller/runtime/BodyStrategyEvaluator.kt")
    engine = source("android-integration/src/main/java/com/povertykiller/runtime/BodyTradingEngine.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert "input.accountMode.equals(\"DEMO\"" not in evaluator
    assert "evidence.accountMode.equals(\"DEMO\"" not in engine
    assert "DEMO-ONLY SAFETY GATE" not in runner



def test_mt5_visual_analysis_uses_one_still_jpeg_and_structured_generate_content():
    processor = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    api = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiLiveVideoSession.kt")
    gradle = source("app/build.gradle.kts")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    assert "liveSession.analyze(prompt, jpeg)" in processor
    assert "GEMINI SCREENSHOT JSON OUTPUT CONTRACT" in processor
    assert "screenshot-reading test" in processor
    assert "models/gemini-3.8-flash:generateContent" in api
    assert "inlineData" in api and '"image/jpeg"' in api
    assert "responseMimeType" in api and '"application/json"' in api
    assert "thinkingLevel" in api
    assert "realtimeInput" not in api and '"video"' not in api
    assert "report_chart_analysis" not in api
    assert "com.squareup.okhttp3:okhttp:4.12.0" in gradle
    assert "BodyScreenRecordingBuffer.append" in capture
    assert "Mt5ChartFrameProcessor.cropForDisplay(bytes)" in capture



def test_gemini_annotation_coordinates_match_the_existing_candle_only_crop():
    processor = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5ChartFrameProcessor.kt")
    vision = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "CHART_TOP_RATIO = 0.145f" in processor
    assert "CHART_BOTTOM_RATIO = 0.675f" in processor
    assert "vertical range 14.5% through 67.5%" in vision
    assert "lower RSI/indicator pane is excluded from the copied candle window" in vision
    assert "vertical range 14.5% through 79.0%" not in vision

def test_robot_can_work_across_mt5_screens_without_a_chart_only_navigation_restriction():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert "FULL MT5 ANDROID ROBOT LESSON" in brain
    assert "not limited" in brain
    assert "Quotes, Chart, Trade/Positions" in brain
    assert "Do not navigate to Quotes" not in brain
    assert "Follow the chart-only order lesson" not in brain
    assert "Never leave MT5" in brain
    assert "not restricted to the chart screen" in brain
    assert "Navigate within the visible MT5 app" in brain
    assert "Do not navigate to account overview" not in brain
    assert "Use only controls visibly" not in brain
def test_verified_non_chart_mt5_screens_are_accepted_for_navigation_but_not_new_entries():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    assert 'val modelMt5ScreenVisible = parsed.optBoolean("mt5_screen_visible", false)' in brain
    assert 'val screenContextOk = visible || (modelMt5ScreenVisible && decision == "WAIT")' in brain
    assert 'frameStillFresh && decisionOk && screenContextOk' in brain
    assert 'val identityOk = visible' in brain


def test_gemini_observation_interval_is_owned_by_robot_not_gemini_response():
    host = source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    assert "requestNextCapture(result.nextCaptureDelayMs)" in host
    assert "GEMINI_OBSERVATION_INTERVAL_MS" not in host


def test_existing_50_question_training_starts_automatically_when_robot_prerequisites_are_ready():
    service = source("android-integration/src/main/java/com/povertykiller/runtime/RobotBackgroundService.kt")
    assert "maybeStartGeminiBodyTraining()" in service
    assert 'status !in setOf("NOT_STARTED", "PAUSED")' in service
    assert "GeminiBodyTrainingEngine.start(applicationContext, keyStore)" in service
    assert "TRAINING_START_RETRY_MS = 5_000L" in service


def test_gemini_vision_uses_compact_recent_memory_without_changing_chat_memory():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    memory = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceMemory.kt")
    chat = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiGuidanceChatClient.kt")
    assert "readCompactVisionBossStateJson()" in brain
    assert "readVerifiedProcedures()?.take(1_200)" in brain
    assert "fun readCompactVisionBossStateJson()" in memory
    assert 'recentLessons(appContext, 4, "MT5_UI_TRAINING")' in memory
    assert 'recentLessons(appContext, 4, "TRADING_STRATEGY_TRAINING")' in memory
    assert 'recentLessons(appContext, 4, "BODY_EYES_HANDS_TRAINING")' in memory
    assert 'recentLessons(appContext, 4, "GEMINI_VISUAL_DECISION")' in memory
    assert "content.take(600)" in memory
    assert "guidanceMemory.readBossStateJson()" in chat


def test_gemini_chart_output_reaches_existing_overlay_with_price_time_metadata_only_when_accepted():
    brain = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiVisionFrameProcessor.kt")
    overlay = source("android-integration/src/main/java/com/povertykiller/runtime/ObservingTradingProcessOverlay.kt")
    assert "ChartAnalysisSnapshot.update(parsed)" in brain
    assert "ChartAnalysisSnapshot.update(it)" not in brain
    assert "current_price (exact currently visible price/quote" in brain
    assert "spread_summary (exact visible spread and its units" in brain
    assert 'parsed.optString("current_price", "NOT READABLE").take(64)' in overlay
    assert 'parsed.optString("spread_summary", "NOT READABLE").take(64)' in overlay
    assert 'append("CURRENT PRICE: ")' in overlay and 'append("SPREAD: ")' in overlay
    for field in ("structure_events", "candle_patterns", "momentum_summary", "liquidity_sweeps", "key_price_levels"):
        assert f'.put("{field}", parsed.optString("{field}"' in overlay
    assert '.put("price_level", item.optString("price_level"' in overlay
    assert '.put("candle_time_epoch_ms", item.optLong("candle_time_epoch_ms"' in overlay
    assert "System.currentTimeMillis() - analysis.optLong(\"updated_at_epoch_ms\", 0L) <= 300_000L" in overlay
    assert 'return snapshot.put("analysis_fresh", age <= expectedInterval + ANALYSIS_GRACE_MS)' in overlay
    assert 'parsed.optLong("next_capture_delay_ms", 120_000L)' in overlay


def test_gemini_event_watches_preserve_demo_test_watches_and_only_demo_pnl_closes_test_positions():
    observer = source("android-integration/src/main/java/com/povertykiller/runtime/RobotLocalObservationEngine.kt")
    runner = source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
    assert "fun replaceGeminiWatchConditions" in observer
    assert 'item.optString("id").startsWith("gemini-")' in observer
    assert "existingNonGeminiWatches + geminiWatches" in observer
    assert 'condition.copy(id = "gemini-$id")' in observer
    assert "if (demoPnlTriggered) DemoTradingTestEngine.onPnlWatchTriggered(context)" in observer
    assert 'condition.type != "CANDLE_CLOSE"' in observer
    assert "if (result.analysisAccepted)" in runner
    assert "RobotLocalObservationEngine.replaceGeminiWatchConditions(appContext, result.watchConditions)" in runner


def test_robot_local_watch_events_request_one_gemini_observation_without_touching_recorder():
    coordinator = source("android-integration/src/main/java/com/povertykiller/runtime/BodyRuntimeCoordinator.kt")
    capture = source("android-integration/src/main/java/com/povertykiller/runtime/Mt5VisionCaptureService.kt")
    assert "RobotLocalObservationEngine.observe(context, packageName, visibleText)" in coordinator
    assert "Mt5VisionCaptureService.requestImmediateCapture()" in coordinator
    assert "requestNextCapture(result.nextCaptureDelayMs)" in source("android-integration/src/main/java/com/povertykiller/runtime/ConnectedPovertyKillerRuntimeHost.kt")
    assert "ROBOT_FRAME_INTERVAL_MS = 200L" in capture
    assert "requestImmediateCapture()" not in source("android-integration/src/main/java/com/povertykiller/runtime/GeminiScreenRobotRunner.kt")
