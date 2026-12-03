# Changelog

All notable changes to the deepidv Android SDK are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.3.1] - Unreleased

First public Android release — same feature set as iOS 1.3.1. The same
flows, screens, results, errors, configuration, languages and styling as the
iOS SDK, in Kotlin and Jetpack Compose. From here on, the two SDKs move their
minor versions together when a feature lands on both.

### Added

- Published to Maven as `com.deepidv:deepidv:1.3.1` (the screens) and
  `com.deepidv:deepidv-core:1.3.1` (the headless API, no Compose).
  `deepidv-core` declares the `INTERNET` permission, so it merges into your
  app. You still declare `CAMERA` yourself.
- Workflows: `DeepIDVWorkflowScreen` takes a `WorkflowSessionSource`:
  `Create` opens a session, `Existing` runs one your backend created, and
  `Resume` continues any unfinished session, started or not, from its current
  step. The `(client, workflowId, user, …)` and `(client, sessionId, …)`
  overloads stay as shorthand. `DeepIDVClient.resumeWorkflowSession` does the
  same headless.
- Workflow runs match iOS: an error screen with **Try again** that continues
  from the current step, a targeted ID retry (a selfie failure retakes only
  the selfie), a submitting screen without Cancel, and a neutral thank-you
  screen ("We've received your details") that closes after 3 s or on Done.
  It never tells the user whether they passed.
  `DeepIDVConfig.showsCompletionScreen` (default `true`) turns it off.
- Typed workflow failures: `WorkflowFailure` (`code`, `category`,
  `userAction`, `isRetryable`, `slot`, `message`) on `WorkflowStepState` and
  `WorkflowRunResult.StepOutcome`, `WorkflowSessionFailure` on
  `WorkflowExecutionState` and `WorkflowRunResult`, and
  `DeepIDVException.apiCode` with `ApiErrorCode`. The screens show the SDK's
  own text for every failure, never the server's.
- `SessionStatus.VERIFIED` and `SessionStatus.REJECTED`: an automatic
  approval or decline uses the same words as `GET /v1/sessions/{id}` and the
  webhooks. `WorkflowUser.phone` is optional (`String?`).
- Native face liveness: `CustomFaceLivenessScreen(client, sessionId, onResult)`
  runs deepidv's own liveness check, in a workflow step or on its own. A
  frosted surround with an oval, a ring that fills through the check, and a
  heads-up before the screen flashes colors. Headless:
  `DeepIDVClient.checkMovementLiveness`, `DeepIDVClient.faceProbe` and
  `DeepIDVClient.makeMovementReplayRecorder`.
- The selfie screen is redesigned to match, uses ML Kit face detection, is in
  color, and holds the photo frozen with a tick before `onResult`.
- Document capture is redesigned: one instruction at a time, a frame that
  changes color as the capture goes, the recognized document's name on the
  frame, a turn-it-over screen, a done screen and a tips sheet. Passports
  auto-capture, and a card held sideways is asked to be turned.
- In workflow ID steps, capture uses deepidv's document classifier when it's
  available, and falls back to on-device checks otherwise. It recognizes the
  documents of classifier v17, waits while a card is upside down, and never
  auto-captures a health card. `DeepIDVConfig.usesDocumentClassifier`
  (default `true`) turns it off.
- ID photos are taken at up to 12 MP and cut to the capture frame, with a
  small margin. Nothing outside the frame is sent. Two extra frames of each
  card front and passport photo page go with the ID step once the classifier
  has answered.
- `DeepIDVConfig.documentCamera` (`DocumentCamera.FRONT` or `BACK`) and
  `DeepIDVConfig.showsDocumentCaptureIntro`. `DeepIDVWorkflowScreen`,
  `DeepIDVVerificationFlow` and `DocumentScannerScreen` take an optional
  `documentCamera` that overrides the config for that screen.
- Guided verification: `DeepIDVVerificationFlow` runs type → document →
  selfie → (anti-cheat) → verify. Pass `igamingSessionId` to run the anti-cheat
  check and read it from `DeepIDVVerificationResult.antiCheat`. A "block"
  verdict ends the flow with `ANTI_CHEAT_BLOCKED`.
- Re-verification by face search: `ReVerifyScreen(client, workflowId, email,
  onResult)` reports a `ReVerifyResult` (`Verified`, or `Failed` with a
  `FailureReason`). You pass the email; the screen never asks for it.
- iGaming checks: `AntiCheatCheckScreen`, and headless
  `DeepIDVClient.checkAntiCheat`, `checkVPN` and `checkIPJurisdiction`.
  `DeviceFingerprint.current(context)` gives a stable per-app device id.
- Every wait, result and error screen shares one design, in light and dark.
- `ProvideDeepIDVAppearance(DeepIDVAppearance(...)) { … }` styles the SDK's
  screens with your brand: an accent color, success / warning / error
  colors, a font family (and one for titles), the corner radius of buttons and
  cards, and `DeepIDVColorScheme` (system, light or dark). Text on a color you
  set turns black or white, whichever reads. Camera screens stay dark.
- The screens are in English, Spanish and French. They follow the device's
  language, or `DeepIDVConfig.language` (`DeepIDVLanguage.ENGLISH`, `SPANISH`,
  `FRENCH`).
- TalkBack announcements for each instruction, headings, and haptics as the
  capture goes.

### Upgrading from the pre-release SDK

- Depend on `com.deepidv:deepidv:1.3.1` instead of `project(":deepidv")`.
  Signatures changed, so recompile everything that uses the SDK.
- The AWS Amplify liveness check is removed: `FaceLivenessScreen`,
  `DeepIDVClient.createLivenessSession`, `DeepIDVClient.fetchLivenessResult`
  and `LivenessSession`. Use `CustomFaceLivenessScreen` with a session your
  backend created, or a workflow with a face-liveness step.
- Core library desugaring is no longer required. Remove
  `isCoreLibraryDesugaringEnabled` and `desugar_jdk_libs` if you added them
  only for the SDK.
- Your app needs `compileSdk` 37 or later and Kotlin 2.3 or later, for either
  artifact.
- `DeepIDVVerificationFlow` no longer runs liveness. `includeLiveness`,
  `confidenceThreshold`, the **Continue anyway** button and
  `DeepIDVVerificationResult.liveness` are removed. Run liveness in a
  workflow instead.
- `DeepIDVException.Kind` lost `FACE_LIVENESS_PROVIDER_ERROR` and gained
  `ANTI_CHEAT_BLOCKED`. In a `when (e.kind)`, delete the old branch and
  handle the new one, or add an `else` branch.
- `DocumentScannerScreen` takes `documentCamera` before `onResult`. If you
  passed `onResult` as the third argument, name it: `onResult = { … }`.
- `onResult` is the last parameter of `DeepIDVWorkflowScreen` and
  `DeepIDVVerificationFlow`. Name it, or pass it as a trailing lambda.
- `failureReason` on `WorkflowStepState` and `WorkflowRunResult.StepOutcome`
  is replaced by `failure: WorkflowFailure?`. Read `failure?.code`.
  `ConflictInfo.failureReason` is unchanged.
- `sessionStatus` reads `SessionStatus.VERIFIED` / `SessionStatus.REJECTED`
  where the server sent `AUTO_APPROVE` / `DECLINED`. Update any code that
  compares the raw value.
- `WorkflowUser.phone` is now `String?`. Code that reads `user.phone` gets a
  nullable value.
- The SDK's internal types are no longer public: `StepSubmissionResult`,
  `SessionUploadSlot`, `IdVerificationSubmission`, `EmptyStepPayload`,
  `LivenessStartPayload`, `LivenessCompletePayload`, the client's raw step
  methods (`submitIdVerificationStep`, `startFaceLivenessStep`,
  `completeFaceLivenessStep`, `uploadSessionFiles`) and
  `DeepfakeDetectionScreen`. Use `DeepIDVWorkflowScreen` and the matching
  `DeepIDVClient` methods.
- The theme tokens `DeepIDVTheme`, `DeepIDVColors`, `DeepIDVTypography`,
  `DeepIDVSpacing` and `GreyScale` are no longer public. Use
  `DeepIDVAppearance` with `ProvideDeepIDVAppearance`.
- `DeepIDVConfig.documentCamera` defaults to `DocumentCamera.FRONT`. On a
  phone, pass `DocumentCamera.BACK` to keep the rear camera.
- The document capture intro is off by default. Pass
  `showsDocumentCaptureIntro = true` to keep it.
- A submitted workflow run ends on a thank-you screen before `onResult`.
  Pass `showsCompletionScreen = false` to report it straight away.
- A step that ends a workflow run with an error now shows an error screen.
  `onResult` fires with the failure when the user closes it.
- Leaving the workflow screen, the guided flow, or the liveness, re-verify or
  anti-cheat screen mid-run (back, navigating away, removing it) now reports
  `CANCELLED` once. Before, `onResult` did not fire. Handle `CANCELLED`, and
  pop the screen when it arrives. `DocumentScannerScreen` and
  `SelfieCaptureScreen` still report nothing when your app navigates away.

### Android differences from iOS

- Liveness and re-verification uploads use the SDK's upload timeout and
  retry server errors. iOS sends them once, without the SDK's upload
  timeout. What you see is the same.
- Language is per client: `DeepIDVConfig.language` applies only to that
  client's screens. On iOS the last client wins.
- The screens survive rotation without opening a session twice. Process death
  is not resumed for you: keep the session id and restart with
  `WorkflowSessionSource.Resume(sessionId)`.
- Leaving the workflow screen, the guided flow, or the liveness, re-verify or
  anti-cheat screen mid-run reports `CANCELLED` once, so `onResult` never goes
  silent there. `DocumentScannerScreen` and `SelfieCaptureScreen` report
  nothing when your app navigates away.
- `checkAntiCheat`, `checkVPN`, `checkIPJurisdiction` and the guided flow
  report a 409 `STEP_NOT_CONFIGURED` as `CONFLICT` with `apiCode`
  `ApiErrorCode.STEP_NOT_CONFIGURED`.
- A malformed `failure` or `step_id` field in a workflow response is read as
  `null` instead of failing the request. iOS throws.
- `CustomFaceLivenessScreen` and `AntiCheatCheckScreen` call `onResult` once
  per attempt. Removing either screen mid-attempt reports `CANCELLED`, and so
  does back during a liveness attempt or while anti-cheat checks the photo.
  The screen then goes blank: remove it when `CANCELLED` arrives. Back during
  the anti-cheat camera shows the `CANCELLED` failure with **Try again**, as
  on iOS.
- When the camera is refused, `ReVerifyScreen` offers **Open Settings** as
  well as **Try again**, because a refused permission stays refused on
  Android.
- There is no Center Stage on Android, so there is nothing to turn off.
- ML Kit face detection is bundled: it works offline and without Google Play
  services, and adds about 33 MB of native libraries across 4 ABIs plus about
  4 MB of models to a universal APK. Ship an App Bundle or use ABI splits.

[1.3.1]: https://github.com/Deep-Identity-Inc/deepidv-sdk-android/tree/1.3.1
