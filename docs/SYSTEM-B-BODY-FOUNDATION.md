# POVERTY KILLER — SYSTEM B: BODY FOUNDATION

Status: owner-approved construction scope and acceptance contract. This document records only the System B body requirements discussed by the owner. It is not a claim that the features are already implemented.

## Purpose

Build System B as a capable, independently operating Android body for POVERTY KILLER. It must be useful without an external AI brain being connected. A future controller can communicate with it through stable command and event interfaces, but System B must not depend on that future connection for its own basic operation.

Preserve the existing project, dashboard appearance, package identity, and working features. Extend or repair existing files where appropriate. Do not delete and replace the project.

## Required body capabilities

### 1. Continuous screen observation

- Provide a user-started screen observation/recording session using Android's supported MediaProjection permission flow.
- While the session is active, the Robot receives a continuous rolling screen recording stream (target up to five timestamped frames per second) in bounded memory. The Robot recording is separate from Gemini still screenshots.
- Gemini receives individual still screenshots only when its own screenshot schedule requests them; Gemini response timing must never pause or slow the Robot recording stream.
- The rolling Robot recording is temporary and memory-bounded by default, not a permanent Gallery video. Do not silently create permanent video or screenshot archives.
- Read the visible screen and collect useful changes, rather than treating a single screenshot as the whole session.
- Filter observations into useful events and state: current foreground app, visible screen text, detected changes, task progress, and visible outcomes.
- Keep observation processing separate from task execution so that recording/observation does not freeze or block commands.
- Use bounded memory and release frame buffers promptly. Keep the Robot rolling recording separate from Gemini still-image delivery; permanent recording retention requires an explicit owner decision.
- Clearly report when capture permission is absent, revoked, the screen is unavailable, or observations are stale. Never claim to see a screen that is not actually being captured.

### 2. Voice conversation and command listening

- Provide a user-started voice session that can keep listening for spoken commands while other body work continues.
- Listening, speech processing, speaking replies, screen observation, and task execution must not block one another.
- Spoken commands must enter the same task/command system as typed commands.
- The body must acknowledge commands and report progress and completion truthfully.
- Provide a clear stop control and visible microphone/session status. Respect Android microphone permission and foreground-service requirements.

### 3. Screen and device actions

- Use Android Accessibility for supported visible-screen actions such as taps, swipes, and text entry.
- Maintain a task lifecycle: received, understood, queued, running, action-dispatched, outcome-observed, verified, failed, or cancelled.
- A request to open an app (for example MetaTrader 5) must result in a real app-open action and a fresh observation confirming what appeared.
- A tap being dispatched is not proof that the intended screen change or trade occurred. Verify the Android gesture callback and resulting visible state before reporting completion.
- Support semantic clicks on visible Accessibility labels as well as coordinate taps, swipes, and focused text entry.
- Keep actions available to the body controller through a documented command interface.

### 4. Persistent memory and learning records

- Persist owner instructions, body events, task history, observations, verified outcomes, and lessons across app restarts.
- Each record must include a stable ID, timestamp, source, status, and relevant evidence/reference.
- Separate raw observations, proposed lessons, owner-approved instructions, and verified lessons.
- Never silently rewrite an owner instruction or promote an untested lesson into an active trading rule.
- Bound storage and provide a clear route to inspect stored records. Do not save raw screen recordings by default.

### 5. Trading strategy library

- Preserve the existing owner-provided EUR/USD strategy rules and their tests.
- Organize strategies as separately identifiable, versioned entries with their market conditions, entry/exit rules, risk parameters, and test results.
- The existing rule set includes EMA 50/200, RSI 14, H1 support/resistance, H1/H4 context with M15 confirmation, engulfing and pin-bar patterns, London and New York session windows, 12–18 pip stop-loss range, 1% maximum estimated trade risk, maximum two daily losses and three daily entries, daily -3% loss and +4% profit protection, no martingale, 50% scale-out at 2R, and a final target up to 4R.
- Strategy storage is not proof of profitability. Each strategy must be tested and its results recorded before it is treated as proven.

## Independence and concurrency

- Robot rolling screen recording must continue while voice commands are received and tasks are executed, subject to Android permission and device resource limits.
- Gemini still screenshots must be a separate consumer of the capture session and must not own or gate Robot recording.
- Voice listening must not cancel or pause an unrelated running task.
- Task execution must not block the observation pipeline.
- Use bounded queues, explicit task ownership, cancellation, timeouts, and persistent task state.
- A crash, force-stop, permission revocation, or reboot must be reported honestly. The body must not silently resume an interrupted task or trading session without an explicit start command.

## Build order

1. Audit existing Android services, application wiring, permissions, and tests.
2. Establish the independent body controller, command/event contract, and persistent task state.
3. Complete continuous screen observation and useful-event filtering.
4. Complete concurrent voice listening and spoken status.
5. Connect Accessibility actions to the task lifecycle and verify visible outcomes.
6. Add durable memory and lesson records.
7. Organize the existing owner-provided strategy rules into the strategy library without changing their meaning.
8. Run unit, integration, Android build, and real-device acceptance tests.

## Acceptance requirements

- A screen observation session can be started and stopped explicitly; frames arrive at the intended cadence while permission remains active.
- A screen frame or observation failure is visible in status and does not masquerade as a successful read.
- The voice session can receive a command while observation or another task is active.
- The body can process a simple spoken app-opening command, perform the action, observe the resulting screen, and report the verified result.
- Accessibility dispatch acceptance and actual action completion are recorded as different states.
- Memory survives process restart and preserves exact owner instructions.
- Existing strategy tests and dashboard regression tests continue to pass.
- APK build success is reported separately from real-phone verification. No real-device behavior is claimed without device evidence.

## Explicit boundaries

- Do not redesign the existing dashboard.
- Do not delete existing working project files or replace the project wholesale.
- Do not add features, settings, trading rules, services, or integrations that are not in this contract or later explicitly requested by the owner.
- Do not change the meaning of existing owner-provided trading rules.
- Do not claim perfect trading, guaranteed profits, uninterrupted Android operation, or unlimited device capability.
