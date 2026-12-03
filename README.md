# deepidv Android SDK

The Android SDK for [deepidv](https://deepidv.com) identity verification, built
with Jetpack Compose and usable from View-based apps through `ComposeView`.
Capture an ID document and a selfie on-device, run server-side OCR, face
detection, and face matching, and run a native **face-liveness** check, all
with only an `x-api-key`.

- **Workflows**: run a server-defined verification workflow (ID verification →
  face liveness) from one composable.
- **Drop-in and composable UI**: a guided identity-verification flow, or the
  individual capture screens to assemble your own.
- **Headless API**: `suspend` functions that take already-captured images. The
  `deepidv-core` artifact has no Compose and no camera code.
- **Re-verification**: recognize a returning applicant by face.
- **iGaming checks**: anti-cheat face dedup, VPN detection, and IP
  jurisdiction.
- **A small dependency set**: OkHttp, kotlinx.serialization and coroutines for
  the core; Compose (no Material), CameraX and bundled ML Kit face detection
  for the screens. See [Size and dependencies](#size-and-dependencies).

**Documentation:** guides, every screen and state, and the full reference are
at [docs.deepidv.com/integrate/sdks/android](https://docs.deepidv.com/integrate/sdks/android/overview).

## Requirements

- Android 7.0 (API 24) or later: `minSdk` 24
- `compileSdk` 37 or later, for either artifact: both AARs declare it, and
  Gradle stops the build below it
- Kotlin 2.3 or later, and Jetpack Compose for the screens (the SDK is built
  with Kotlin 2.4 and Compose BOM 2026.08.00; Kotlin 2.2 can't read its
  metadata)
- A host-declared **`android.permission.CAMERA`** for the camera screens (see
  [Camera & permissions](#camera--permissions))

Core library desugaring is not required.

## Installation

The SDK ships as two Maven artifacts with one version:

| Artifact                         | What it holds                                                     |
| -------------------------------- | ----------------------------------------------------------------- |
| `com.deepidv:deepidv:1.3.1`      | The screens (Compose). Brings `deepidv-core` with it.             |
| `com.deepidv:deepidv-core:1.3.1` | The headless API only: no Compose, no CameraX, no ML Kit.         |

Make sure your build resolves from Maven Central, in `settings.gradle.kts`:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

Then add one of the two to your app module:

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("com.deepidv:deepidv:1.3.1")         // screens + headless API
    // implementation("com.deepidv:deepidv-core:1.3.1") // headless API only
}
```

Until 1.3.1 is published to Maven Central, build this repository with
`./gradlew publishToMavenLocal` and add `mavenLocal()` to the repositories
above. Do the same to try any unreleased build.

- `deepidv-core` declares `android.permission.INTERNET`, so it merges into your
  manifest. You declare `CAMERA` yourself.
- If you set `DeepIDVConfig.language` and ship an Android App Bundle, turn off
  language splits. See [Languages](#languages).

Release notes for every version are in [CHANGELOG.md](CHANGELOG.md).

## Quick start

Configure a client with your `x-api-key`, then call one of the headless
methods. They take already-captured images, with no camera involved. In an app
you ship, don't embed the key: see
[Proxying through your backend](#proxying-through-your-backend).

The Kotlin snippets in this README use these imports. Headless snippets are
`suspend` functions; screen snippets are `@Composable` functions.

```kotlin
// Imports used by the snippets in this README
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.deepidv.AntiCheatResult
import com.deepidv.ApiErrorCode
import com.deepidv.DeepIDVClient
import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import com.deepidv.DeepIDVLanguage
import com.deepidv.DeviceFingerprint
import com.deepidv.DocumentCamera
import com.deepidv.DocumentType
import com.deepidv.FaceLivenessResult
import com.deepidv.FileInput
import com.deepidv.ReVerifyResult
import com.deepidv.WorkflowRunResult
import com.deepidv.WorkflowSessionFailure
import com.deepidv.WorkflowUser
import com.deepidv.ui.document.DocumentScannerScreen
import com.deepidv.ui.flow.DeepIDVVerificationFlow
import com.deepidv.ui.igaming.AntiCheatCheckScreen
import com.deepidv.ui.liveness.CustomFaceLivenessScreen
import com.deepidv.ui.liveness.FaceProbe
import com.deepidv.ui.liveness.faceProbe
import com.deepidv.ui.liveness.makeMovementReplayRecorder
import com.deepidv.ui.reverify.ReVerifyScreen
import com.deepidv.ui.theme.DeepIDVAppearance
import com.deepidv.ui.theme.ProvideDeepIDVAppearance
import com.deepidv.ui.workflow.DeepIDVWorkflowScreen
import com.deepidv.ui.workflow.WorkflowSessionSource
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
```

```kotlin
suspend fun quickStart(frontJpeg: ByteArray, backJpeg: ByteArray, selfieJpeg: ByteArray) {
    val client = DeepIDVClient(apiKey = "your-api-key")

    // ID scan → OCR. Only the front is read; a back image (if given) is uploaded
    // and its key returned, but not separately scanned. Passports are front-only.
    val scan = client.scanDocument(
        front = FileInput.Bytes(frontJpeg),
        back = FileInput.Bytes(backJpeg), // omit for passports / single-sided
        type = DocumentType.DRIVERS_LICENSE,
    )
    Log.d("deepidv", "${scan.fullName} ${scan.documentNumber} ${scan.confidence}") // confidence is 0–1

    // Identity verify → combined OCR + face detect + face compare.
    val verify = client.verifyIdentity(
        documentFront = FileInput.Bytes(frontJpeg),
        selfie = FileInput.Bytes(selfieJpeg),
        type = DocumentType.PASSPORT,
    )
    Log.d("deepidv", "${verify.verified} ${verify.faceMatch.confidence}") // confidences are 0–100
}
```

Build one client and keep it: it is immutable, takes no `Context`, and is safe
to share across coroutines.

A `FileInput` is `FileInput.Bytes(ByteArray)`, `FileInput.File(java.io.File)`,
`FileInput.ContentUri(Uri, ContentResolver)` (what the photo picker hands
back), or `FileInput.Base64(String)` (raw base64 or a `data:` URL). Images must
be JPEG or PNG and ≤ 15 MiB; the SDK uploads each through a presigned URL
before calling the endpoint. An input that can't be read fails with
`VALIDATION` before any request is sent.

### Document types

`DocumentType` is `PASSPORT`, `ID_CARD`, `DRIVERS_LICENSE`, or `AUTO`. `AUTO`
lets the server classify the document and is useful **only** on the headless
`scanDocument` and `verifyIdentity` methods, where it is the default. The
capture screens need an explicit type up front, because the front-only
(passport) vs. front-and-back (cards) capture rule must be known before the
camera starts. `DocumentType.pickable` lists the three concrete types.

### Configuration

`DeepIDVClient(apiKey = …)` applies the defaults. For full control, pass a
`DeepIDVConfig`:

```kotlin
fun makeClient(): DeepIDVClient {
    val config = DeepIDVConfig(
        apiKey = "your-api-key",
        baseUrl = "https://api.deepidv.com",   // default
        timeout = 30.seconds,                  // per attempt
        maxRetries = 3,                        // 429, 5xx, network and timeout errors
        initialRetryDelay = 500.milliseconds,  // backoff base
        uploadTimeout = 120.seconds,           // per upload attempt
        documentCamera = DocumentCamera.FRONT, // the default; BACK on a phone pointed at the ID
        showsDocumentCaptureIntro = false,     // the default; true shows a framing-tips intro before the camera
        usesDocumentClassifier = true,         // the default; document recognition during workflow ID capture
        showsCompletionScreen = true,          // the default; false skips the closing thank-you screen
        language = null,                       // the default follows the device; or DeepIDVLanguage.SPANISH, …
    )
    return DeepIDVClient(config)
}
```

The resolved configuration is readable on `client.config`. An invalid value (a
blank key, a malformed URL, a negative retry count, a zero timeout) throws
`IllegalArgumentException` from the constructor. `toString()` redacts the key.

## Camera & permissions

The capture screens use the camera, so the **host app must declare
`CAMERA`** in its `AndroidManifest.xml`. The SDK doesn't add it for you:

```xml
<uses-permission android:name="android.permission.CAMERA" />
```

`deepidv-core` on its own needs no camera permission.

Each camera screen asks for the permission when it opens. If the user
**refuses**, the screen reports `onResult(Result.failure(…))` with kind
`CAMERA_PERMISSION_DENIED` **and** shows a button that opens the app's
settings. If the user **backs out**, the screen reports kind `CANCELLED`,
distinct from a real failure, so you can tell "user quit" apart from an error.

- The SDK binds its camera through the process-wide CameraX
  `ProcessCameraProvider` and calls `unbindAll()` when its camera starts, so
  any CameraX use cases your app has bound are unbound while an SDK camera
  screen runs. Rebind yours after the SDK screen closes. When an SDK camera
  stops, it unbinds only its own use cases.
- Selfies and the liveness check always use the front camera. Document photos
  use `DeepIDVConfig.documentCamera` unless a screen's `documentCamera`
  parameter overrides it. A camera the device lacks falls back to the other
  one.
- The screen stays awake while a camera is capturing.

## Data safety

Google Play asks every app for a **Data safety** form. Play can't read an
SDK's data declarations, so declare what the SDK sends in your app's form. The
data goes to deepidv (or to your backend, if you proxy) only to verify the
applicant:

| Play data type                                       | What the SDK sends                                                                                     | When                                                                       |
| ---------------------------------------------------- | ------------------------------------------------------------------------------------------------------ | -------------------------------------------------------------------------- |
| Photos and videos › Photos                           | ID document images, selfies, and liveness frames.                                                      | When a screen or headless method sends them. (`SelfieCaptureScreen` sends nothing: it hands the photo to you.) |
| Photos and videos › Videos                           | The liveness replay clip.                                                                              | During a liveness check, when the device can record one.                   |
| Personal info › Name, Email address, Phone number    | The `WorkflowUser` fields (`phone` is optional). The `email` you pass to `ReVerifyScreen`.             | When the SDK creates a workflow session, and when it re-verifies.          |
| Personal info › User IDs                             | `WorkflowUser.externalId`.                                                                             | Only when **your app** passes one.                                         |
| Device or other IDs                                  | The `deviceFingerprint` you pass to `checkAntiCheat` or `AntiCheatCheckScreen`.                        | Only when **your app** passes one. See [Device fingerprints](#device-fingerprints). |
| Location › Approximate location                      | The `ipAddress` you pass to `checkVPN` or `checkIPJurisdiction`. The jurisdiction check turns it into a location. | Only when **your app** passes one.                                  |

**Face images.** deepidv uses the selfie, liveness frames and replay clip to
compare the applicant's face with the photo on their ID, to check that a real
person is present, to recognize a returning applicant (re-verification), and to
find a face that has already signed up (anti-cheat). Play has no separate
"biometric" data type, so these images sit under Photos and videos. Say in your
privacy policy that face images are used this way.

For each of these, answer the form like this:

- **Collected:** yes. The data leaves the device.
- **Shared:** no, when deepidv processes it on your behalf as your service
  provider. Play doesn't count a transfer to a service provider as sharing.
- **Purposes:** App functionality, and Fraud prevention, security, and
  compliance.
- **Encrypted in transit:** yes. The SDK talks to `https://api.deepidv.com` and
  uploads to HTTPS presigned URLs. Keep your own `baseUrl` on HTTPS if you
  proxy.
- **Used for tracking or advertising:** no. deepidv's own code has no
  analytics or tracking, includes no ads SDK, and doesn't read the advertising
  ID.

**Diagnostics from ML Kit.** The bundled ML Kit face detection
(`com.google.mlkit:face-detection`) sends usage diagnostics to Google through
Google's data transport libraries (`com.google.android.datatransport`). Per
[Google's ML Kit data disclosure](https://developers.google.com/ml-kit/android-data-disclosure),
this covers device information, app information (package name and version),
per-installation identifiers, performance metrics, API configuration and error
codes, used for diagnostics and usage analytics and encrypted in transit.
deepidv doesn't receive it, and Google's disclosure documents no way to turn it
off. Declare it in your form per Google's disclosure; you decide how your app
answers. Google names no Play data types; the closest matches are:

| Play data type                           | From ML Kit                                                                      |
| ---------------------------------------- | -------------------------------------------------------------------------------- |
| App info and performance › Diagnostics   | Device and app information, performance metrics, API configuration, error codes |
| App info and performance › Crash logs    | Error codes, if you count them as crash data                                     |
| Device or other IDs                      | Per-installation identifiers                                                     |

The data transport library (`transport-backend-cct`) also merges the
install-time `ACCESS_NETWORK_STATE` permission into your manifest.

**Nothing stays on the device after the result.** Captures are held in memory
and handed to your `onResult`. The liveness replay clip is a temporary file in
your app's cache, deleted when the attempt ends; one left behind by a killed
process is deleted the next time your app records a clip. The SDK writes no
preferences. The one exception is `DeviceFingerprint.current`, which keeps a
small random id in a file only on devices where `ANDROID_ID` is unusable.

## Workflows

`DeepIDVWorkflowScreen` runs a server-defined verification workflow, for
example **ID verification → face liveness**, step by step against one session.
Supported steps are `ID_VERIFICATION` and `FACE_LIVENESS`; a workflow
containing any other step fails with `VALIDATION`.

Let the screen create the session:

```kotlin
@Composable
fun VerifyApplicant(client: DeepIDVClient, onDone: () -> Unit) {
    DeepIDVWorkflowScreen(
        client = client,
        source = WorkflowSessionSource.Create(
            workflowId = "your-workflow-id",
            user = WorkflowUser(
                email = "applicant@example.com",
                firstName = "Jane",
                lastName = "Doe",
                phone = "+15555550100",      // optional, E.164
                externalId = "your-user-id", // optional
            ),
        ),
    ) { result ->
        result
            .onSuccess { run -> Log.d("deepidv", "${run.sessionStatus.value} ${run.steps.map { it.status }}") }
            .onFailure { error -> Log.w("deepidv", "workflow error: $error") }
        onDone() // pop this screen
    }
}
```

`phone` is optional, but a workflow that includes a phone verification step
needs one. Field formats are checked by the server; a malformed one fails with
`VALIDATION`. `WorkflowSessionSource.Create` also takes an optional
`expiresInHours` (1–8760; `null` keeps the workflow's default).

Or run a session your backend created
(`POST /v1/workflows/{workflow_id}/sessions`), passing the app only its id:

```kotlin
@Composable
fun RunBackendSession(client: DeepIDVClient, sessionId: String, onDone: () -> Unit) {
    DeepIDVWorkflowScreen(
        client = client,
        source = WorkflowSessionSource.Existing(sessionId),
    ) { _ -> onDone() }
}
```

The `DeepIDVWorkflowScreen(client, workflowId, user, …)` and
`DeepIDVWorkflowScreen(client, sessionId, …)` overloads are shorthand for
`Create` and `Existing`.

- The result is a `WorkflowRunResult`: the session's `sessionStatus` and
  `sessionProgress`, each step's status, attempt count, and typed `failure`,
  and a `sessionFailure` when the run ended without reaching submission. See
  [Workflow failures](#workflow-failures).
- A run that ends `FAILED` because a step's attempts ran out is still a
  completed run: it arrives as a success, with `sessionFailure` set. A failure
  is reserved for errors (network, permission, cancellation, …).
- When a step ends the run with an error, the screen shows an error screen and
  reports the failure once the applicant closes it. Connectivity and server
  faults also offer **Try again**, which continues from the current step.
- A submitted run ends on a neutral thank-you screen that closes itself after 3
  seconds or on **Done**, and `onResult` fires when it closes. It looks the
  same whatever the decision. Set `DeepIDVConfig.showsCompletionScreen` to
  `false` to report the run straight away.
- When the workflow decides automatically, `sessionStatus` already reads
  `SessionStatus.VERIFIED` or `SessionStatus.REJECTED`. Otherwise the decision
  is made server-side after the run (for example in manual review); read it
  from your backend or the webhooks.
- `WorkflowSessionSource.Existing` only runs a session that has never been
  submitted to: one that has already started, or is terminal, fails with
  `CONFLICT`. To continue a started session, resume it.
- `documentCamera` overrides `DeepIDVConfig.documentCamera` for the document
  photos only; `null` keeps the config's.

**Lifecycle.** `onResult` fires exactly once per run.

- **Rotation** and other configuration changes keep the run: the session is
  not opened twice, and the step in progress is neither restarted nor
  re-submitted. The result reaches the new Activity's `onResult` once.
- **Leaving the screen mid-run** (back, navigating away, removing it from
  composition) reports `CANCELLED` once. Leaving the thank-you screen reports
  the run. The SDK makes no call to abandon the session; it stays open until
  it expires on the server.
- **Back on an error screen** does what **Close** does: it reports the error
  shown (for example `AUTHENTICATION`, `NOT_FOUND`, `CONFLICT` with
  `ApiErrorCode.SESSION_TERMINAL`, or `VALIDATION` for an unsupported step),
  not `CANCELLED`. Removing the screen while an error shows still reports
  `CANCELLED`.
- **Back while photos are being sent** is ignored: the upload continues, and
  your back handler isn't reached.
- **Process death** delivers nothing: the process is gone, so no `onResult`
  runs. When the screen is shown again it starts over from its source, and a
  `Create` source opens a new session. Keep the session id your backend saw
  and restart with `WorkflowSessionSource.Resume(sessionId)`.
- **Activity destroyed without a configuration change** (the "Don't keep
  activities" developer option, or the system reclaiming a background
  Activity): `onResult` first receives `CANCELLED`, and then, when the
  Activity is recreated, a fresh run starts from the source. Use the same
  `Resume` pattern as for process death. This applies to
  `DeepIDVVerificationFlow` too, which starts the flow over.
- **Pop the screen's destination when `onResult` fires.** A finished run
  renders nothing, so navigating back to it shows an empty background.
- **Starting a different run:** the client and source are read once per screen
  instance. Wrap the screen in `key(source) { … }` to start a new run.
  Changing the key removes the old screen, so a run in progress reports
  `CANCELLED` before the new one starts. `documentCamera` and `onResult` are
  read on every composition.
- The thank-you screen's 3-second timer restarts on rotation.

### Resuming a session

A run can end before the session is finished: the applicant cancels, the app
is killed, or a step ends on an error. The session is still open on the
server, so continue it from its current step instead of creating a new one:

```kotlin
// With UI: continues from the session's current step.
@Composable
fun ContinueVerification(client: DeepIDVClient, sessionId: String, onDone: () -> Unit) {
    DeepIDVWorkflowScreen(
        client = client,
        source = WorkflowSessionSource.Resume(sessionId),
    ) { _ -> onDone() }
}

// Headless: inspect where the session stands before showing UI.
suspend fun inspectSession(client: DeepIDVClient, sessionId: String) {
    try {
        val state = client.resumeWorkflowSession(sessionId)
        Log.d("deepidv", "resuming at step ${state.currentStep}, attempts left ${state.attemptsRemaining}")
    } catch (e: DeepIDVException) {
        if (e.apiCode != ApiErrorCode.SESSION_TERMINAL) throw e
        val final = client.fetchWorkflowState(sessionId) // read the outcome instead
        Log.d("deepidv", "already finished: ${final.status.value}")
    }
}
```

- Resuming works for any session that isn't finished, whether or not it has
  been started.
- The session keeps its attempt budget: attempts used before the resume stay
  used.
- Captures from the earlier run are not kept. The current step starts again
  from its beginning (type selection for ID verification, a new capture for
  face liveness), even when its last attempt failed. To tell the applicant why
  that attempt failed, read `steps[i].failure` from the state returned by
  `resumeWorkflowSession` before showing the screen.
- The final `WorkflowRunResult` covers the whole session, including the steps
  completed before the resume.
- A finished session (submitted, completed, failed, or expired) can't be
  resumed. The screen shows an error, and reports `CONFLICT` with
  `apiCode == ApiErrorCode.SESSION_TERMINAL` when the applicant closes it.

The headless helpers `createWorkflowSession(workflowId, user, expiresInHours)`,
`startWorkflowSession(sessionId)`, `resumeWorkflowSession(sessionId)`, and
`fetchWorkflowState(sessionId)` expose the same session lifecycle without UI.
`fetchWorkflowState` is read-only and safe to poll; `attemptsRemaining` is
`null` when attempts are unlimited.

## Workflow failures

Failures are typed, so you can branch on them without parsing strings.

- **`WorkflowFailure`**: why a step's most recent attempt failed a check. It is
  on every step outcome (`WorkflowRunResult.steps[i].failure`,
  `WorkflowExecutionState.steps[i].failure`), both while the step can still be
  retried and once it has failed for good.
- **`WorkflowSessionFailure`**: why a run ended without reaching submission.
  It is on `WorkflowRunResult.sessionFailure` and
  `WorkflowExecutionState.sessionFailure`.

```kotlin
fun handleRun(result: Result<WorkflowRunResult>) {
    result
        .onSuccess { run ->
            val failure = run.sessionFailure ?: return@onSuccess
            when (failure.code) {
                WorkflowSessionFailure.Code.ATTEMPTS_EXHAUSTED ->
                    Log.i("deepidv", "Failed at ${failure.stepId?.value}: ${failure.failure?.code?.value}")
                WorkflowSessionFailure.Code.SESSION_EXPIRED ->
                    Log.i("deepidv", "Expired: start a new session")
                else -> Unit
            }
        }
        .onFailure { error ->
            val e = error as? DeepIDVException ?: return@onFailure
            if (e.apiCode == ApiErrorCode.SESSION_TERMINAL) Log.i("deepidv", "Already finished")
            when (e.kind) {
                DeepIDVException.Kind.CANCELLED -> Unit
                else -> Log.w("deepidv", "workflow error", e)
            }
        }
}
```

A `WorkflowFailure` carries:

| Field         | Meaning                                                                                                                                                  |
| ------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `code`        | The specific cause (table below).                                                                                                                        |
| `category`    | Coarse grouping: `DOCUMENT`, `SELFIE`, `FACE_MATCH`, `LIVENESS`, `OTHER`.                                                                                |
| `userAction`  | What the applicant should do next: `RETAKE_DOCUMENT`, `USE_DIFFERENT_DOCUMENT`, `RETAKE_SELFIE`, `RETRY_LIVENESS`, `RETRY_STEP`, `NONE`.                 |
| `isRetryable` | Whether the step can still be submitted again. `false` once its attempts have run out.                                                                   |
| `slot`        | The document the failure is about (`WorkflowDocumentSlot.PRIMARY`, `SECONDARY`, `TERTIARY`), when it is document-specific.                              |
| `message`     | A developer-facing description from the server.                                                                                                          |

`WorkflowFailure.Code`:

| Code                           | Meaning                                                      |
| ------------------------------ | ------------------------------------------------------------ |
| `ID_FACE_NOT_DETECTED`         | No face photo was found on the ID.                           |
| `ID_TEXT_NOT_READABLE`         | The text on the ID couldn't be read.                         |
| `DOCUMENT_TYPE_NOT_ACCEPTED`   | The workflow doesn't accept this type of document.           |
| `DOCUMENT_TYPE_UNRECOGNIZED`   | The document couldn't be recognized as the selected type.    |
| `DOCUMENT_TYPE_LOW_CONFIDENCE` | The document type was recognized with too little confidence. |
| `SELFIE_FACE_NOT_DETECTED`     | No face was found in the selfie.                             |
| `SELFIE_MULTIPLE_FACES`        | More than one face was found in the selfie.                  |
| `SELFIE_ID_FACE_MISMATCH`      | The selfie doesn't match the face on the ID.                 |
| `LIVENESS_ID_MISMATCH`         | The face in the liveness check doesn't match the ID.         |
| `LIVENESS_FAILED`              | The liveness check didn't pass.                              |
| `UNKNOWN`                      | The server couldn't classify the failure.                    |

`WorkflowSessionFailure.Code`:

| Code                 | Meaning                                                                    |
| -------------------- | -------------------------------------------------------------------------- |
| `ATTEMPTS_EXHAUSTED` | The session ran out of attempts. `stepId` and `failure` say where and why. |
| `STEP_BLOCKED`       | A step failed in a way that can't be retried.                              |
| `SESSION_EXPIRED`    | The session expired before it was finished.                                |

- **Codes are open sets.** `WorkflowFailure.Code`, `WorkflowSessionFailure.Code`
  and `ApiErrorCode` are value classes, not enums: a newer server can send a
  code this SDK version has no constant for, and it arrives as-is in `value`.
  Compare against the constants and keep an `else` branch. Prefer `category`
  and `userAction` for decisions: they are small and stable.
- **`message` fields are not for display.** `WorkflowFailure.message` and
  `DeepIDVException.message` are developer strings for logs. The SDK's own
  screens never show them; build applicant-facing text from `code` /
  `userAction`.
- **The SDK acts on `userAction` for you.** In `DeepIDVWorkflowScreen`, a
  selfie failure retakes only the selfie, a document type the workflow doesn't
  accept returns to the type picker for that document, a document that
  couldn't be read is captured again with the same type, and a liveness ↔ ID
  mismatch explains itself on the liveness retry screen.
- A malformed `failure` or `step_id` field in a workflow response is read as
  `null` instead of failing the request, so an advisory field never aborts an
  applicant's run. (iOS throws.)
- Scores and thresholds are not exposed. `FaceLivenessResult.confidence` is
  `null` on a failed workflow liveness attempt.

## Drop-in guided flow

`DeepIDVVerificationFlow` runs the whole identity verification in one
composable: document-type select → guided front/back capture → selfie →
`verifyIdentity`. It returns `DeepIDVVerificationResult(identity, antiCheat)`.
It doesn't include face liveness: for identity verification **plus** liveness,
use [`DeepIDVWorkflowScreen`](#workflows).

```kotlin
@Composable
fun GuidedVerification(client: DeepIDVClient, onDone: () -> Unit) {
    DeepIDVVerificationFlow(client = client) { result ->
        result
            .onSuccess { outcome -> Log.d("deepidv", "verified: ${outcome.identity.verified}") }
            .onFailure { error -> Log.w("deepidv", "failed: $error") }
        onDone()
    }
}
```

The flow has the same lifecycle as the workflow screen: it survives rotation
without sending a call twice, leaving it mid-flow reports `CANCELLED` once,
and process death starts it over. It also takes `documentCamera` and
`igamingSessionId` (see [iGaming checks](#igaming-checks)).

## Composable screens

Assemble your own flow from the individual screens, each taking a result
callback:

- **`DocumentTypePicker(onSelect, modifier, language)`**: the document-type
  selection step (Passport / ID card / Driver's license). Its rows, headings
  and close button follow the SDK language and the system font scale.
- **`DocumentScannerScreen(client, documentType, documentCamera, onResult, modifier)`**:
  guided document capture and OCR → `DocumentScanResult`. `documentCamera`
  (optional) overrides `DeepIDVConfig.documentCamera` for this screen. It comes
  **before** `onResult`, so pass `onResult` by name.
- **`SelfieCaptureScreen(onResult, modifier, language)`**: a front-camera
  selfie capture that returns the captured `FileInput` for you to pass to
  `verifyIdentity`. After auto-capture the photo is held, frozen in the oval
  with a tick, for about 900 ms before `onResult` fires; backing out during that
  hold reports `CANCELLED`. If the app goes to the background, the selfie
  starts over when the user comes back. Inside a workflow ID step, its
  subtitle follows the step's `faceFrontPhotoOnly` setting.
- **`CustomFaceLivenessScreen(client, sessionId, onResult, modifier)`**: the
  face-liveness check → `FaceLivenessResult` (see [Face liveness](#face-liveness)).
- **`AntiCheatCheckScreen(client, sessionId, deviceFingerprint, onResult, modifier)`**:
  face capture plus the iGaming anti-cheat check (see [iGaming checks](#igaming-checks)).

In these screens the callback is not the last parameter, so a trailing lambda
doesn't compile: pass `onResult` (or `onSelect`) by name.

```kotlin
@Composable
fun ScanId(client: DeepIDVClient, onDone: () -> Unit) {
    DocumentScannerScreen(
        client = client,
        documentType = DocumentType.ID_CARD,
        documentCamera = DocumentCamera.BACK, // optional
        onResult = { result ->
            result.onSuccess { scan -> Log.d("deepidv", "document number: ${scan.documentNumber}") }
            onDone()
        },
    )
}
```

Document capture is automatic. If it hasn't fired 8 seconds after a document
comes into view (15 seconds into a side at the latest), because of glare, low
light or motion, a **manual shutter** appears so the user is never stuck.
Two-sided documents are captured front then back; passports are front-only.
`DocumentScannerScreen` runs on the on-device checks only: deepidv's document
classifier runs inside workflow ID steps, when the session allows it and
`DeepIDVConfig.usesDocumentClassifier` is on. If the classifier isn't
available, capture falls back to the on-device checks and the step still
captures. That happens on a 403 (your organization isn't allow-listed), when
the session id is refused, or when the classifier doesn't answer in time.
Until the classifier has answered once, the step submits no classifier
fields.

`DocumentScannerScreen` and `SelfieCaptureScreen` report nothing when your app
simply navigates away from them.

### View-based apps

No `Fragment` or `View` wrappers are shipped. Host any SDK screen in a
`ComposeView`:

```kotlin
class VerifyActivity : ComponentActivity() {
    private val client = DeepIDVClient(apiKey = "your-api-key")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(
            ComposeView(this).apply {
                setContent {
                    DeepIDVVerificationFlow(client = client) { result ->
                        Log.d("deepidv", "verified: ${result.getOrNull()?.identity?.verified}")
                        finish()
                    }
                }
            },
        )
    }
}
```

A `ComposeView` in a `ComponentActivity` or a `Fragment` finds a
`ViewModelStoreOwner`, which is what keeps a run alive across rotation.
Without one, a rotation reports `CANCELLED` and then starts a fresh run.

## Face liveness

The simplest way to run liveness is a [workflow](#workflows) with a
`FACE_LIVENESS` step.

To run the liveness step on its own, use `CustomFaceLivenessScreen` with a
workflow session your backend created. The SDK fetches the challenge, runs the
native capture on-device (face movement, optionally with a colored-light
sequence), uploads the frames, and returns the server-scored outcome:

```kotlin
@Composable
fun LivenessCheck(client: DeepIDVClient, sessionId: String, onDone: () -> Unit) {
    CustomFaceLivenessScreen(
        client = client,
        sessionId = sessionId,
        onResult = { result ->
            result
                .onSuccess { liveness ->
                    // A completed-but-not-live check is a SUCCESS with passed == false,
                    // not an error, and the screen offers Try again.
                    Log.d("deepidv", "${liveness.status} ${liveness.confidence} ${liveness.passed}")
                    if (liveness.passed) onDone()
                }
                .onFailure { error ->
                    // Camera permission, cancellation, capture, or network failure.
                    if ((error as? DeepIDVException)?.kind == DeepIDVException.Kind.CANCELLED) onDone()
                }
        },
    )
}
```

- **Pass/fail is computed server-side**: the challenge type and pass threshold
  live in the workflow step's configuration, and the SDK surfaces `passed`
  verbatim.
- No imagery ever comes back to the app: the result is exactly
  `FaceLivenessResult(status, confidence, passed)`.
- `FACE_LIVENESS` must be the session's **current** step: the server runs
  workflow steps in order and rejects an out-of-order submission with
  `CONFLICT`.
- **`onResult` fires once per attempt, not once per screen.** A not-live
  result offers **Try again**, which creates a new liveness session and reports
  again. Decide from the result: for example, close on `passed == true` or on
  an error you won't retry.
- A refused camera reports `CAMERA_PERMISSION_DENIED` once; the screen then
  points the applicant to Settings.
- **Removing the screen** while an attempt is in progress stops it (no upload,
  `complete` or result call outlives the screen) and reports `CANCELLED` once.
  So does **system back** during an attempt. The screen then shows a blank
  dark screen, with no error and no Try again, and stops handling back, so the
  next back press reaches your app. **Remove the screen when `onResult`
  reports `CANCELLED`.** A rotation never cancels, and a result already
  reported is never followed by `CANCELLED`.
- **Backgrounding or locking** the screen mid-capture stops the camera. On
  return the challenge restarts from framing for the same liveness session,
  and no attempt is used up. An upload already in flight continues.
- **Rotation** mid-upload neither creates a second session nor uploads twice;
  rotation mid-capture restarts the camera and challenge for the same session.
  A rotation while the first camera-permission dialog is up is handled: the
  answer still reaches the check.
- **"Don't keep activities"** (Activity destroyed without a configuration
  change): the screen reports `CANCELLED`, and a new liveness session is
  created when it is shown again. **Process death delivers nothing.**
- The screen is always dark, and stays awake while capturing.

**Headless.** `client.checkMovementLiveness(sessionId, frames, clip)` scores
3–8 JPEG frames you captured yourself (movement challenge only; a step set to
the light challenge fails with `VALIDATION`). More than 8 are down-sampled
evenly, keeping the first and the last. Use `client.faceProbe(…)` on each
camera frame to decide when to capture, and `client.makeMovementReplayRecorder()`
to attach an optional replay clip:

```kotlin
suspend fun headlessLiveness(
    client: DeepIDVClient,
    sessionId: String,
    cameraFrames: List<Bitmap>, // upright frames, farthest to closest
): FaceLivenessResult {
    val recorder = client.makeMovementReplayRecorder()
    try {
        val frames = withContext(Dispatchers.Default) {
            cameraFrames.mapNotNull { frame ->
                recorder.append(frame) // every frame, off the main thread
                val probe = client.faceProbe(frame)
                val usable = probe.faceCount == 1 &&
                    probe.centerOffset <= FaceProbe.CENTERED_MAX_OFFSET &&
                    probe.widthRatio >= FaceProbe.CENTERED_MIN_WIDTH
                if (usable) {
                    val jpeg = ByteArrayOutputStream()
                    frame.compress(Bitmap.CompressFormat.JPEG, 90, jpeg)
                    FileInput.Bytes(jpeg.toByteArray())
                } else {
                    null
                }
            }
        }
        val clip = recorder.finish() // null when the device can't record one
        return client.checkMovementLiveness(sessionId = sessionId, frames = frames, clip = clip)
    } finally {
        recorder.finish() // always: releases the encoder and deletes the temporary clip
    }
}
```

- `faceProbe(image: Bitmap, rotationDegrees: Int = 0)` and
  `faceProbe(image: Image, rotationDegrees: Int)` (YUV_420_888) are `suspend`,
  unlike the synchronous iOS call, because ML Kit is asynchronous. They are
  main-safe and cancellable. A CameraX analyzer passes `proxy.image!!` and
  `proxy.imageInfo.rotationDegrees`; the pixels are copied first, so the proxy
  may be closed as soon as the call returns. A frame that can't be read, a
  non-YUV `Image`, or a detector that doesn't answer within 2 seconds gives a
  probe with `faceCount == 0`, not an error.
- `FaceProbe` gives `faceCount`, `widthRatio` (larger is closer) and
  `centerOffset` (0 is centered), with the SDK's own thresholds as
  `FaceProbe.CENTERED_MAX_OFFSET`, `FaceProbe.CENTERED_MIN_WIDTH` and
  `FaceProbe.CLOSE_TARGET_WIDTH`.
- Call `MovementReplayRecorder.append(image, rotationDegrees)` or
  `append(bitmap)` for every frame, **off the main thread**: the frame is
  copied on the calling thread.
- **Always call `finish()` in a `finally`**, even when the attempt is
  abandoned. Until then the recorder holds a started hardware video encoder
  and a temporary video of the applicant's face in your app's cache. A second
  `finish()` returns `null`.

## Re-verify flow

`ReVerifyScreen(client, workflowId, email, onResult, modifier)` re-verifies a
returning applicant. Showing it creates the re-verification, runs the liveness
challenge, uploads the capture, and reports one result:

```kotlin
@Composable
fun ReVerifyApplicant(client: DeepIDVClient, email: String, onDone: () -> Unit) {
    ReVerifyScreen(
        client = client,
        workflowId = "your-workflow-id",
        email = email,
        onResult = { result ->
            result
                .onSuccess { outcome ->
                    if (outcome is ReVerifyResult.Verified) {
                        // The applicant is the user of originalSessionId.
                        Log.d("deepidv", "re-verified: ${outcome.userId} ${outcome.originalSessionId}")
                    } else if (outcome is ReVerifyResult.Failed) {
                        // Not re-verified: show your own copy for the reason.
                        Log.d("deepidv", "not re-verified: ${outcome.reason}")
                    }
                }
                .onFailure { error ->
                    // CANCELLED means it was closed or removed before an outcome.
                    Log.w("deepidv", "re-verification error: ${(error as? DeepIDVException)?.kind}")
                }
            onDone() // the screen draws nothing once it has reported
        },
    )
}
```

- **You name the applicant.** Pass the email of a user in your organization
  who was verified on this workflow before. The screen never asks for it. It is
  matched case-insensitively, and surrounding whitespace is ignored. Their face
  is matched against that user's verified sessions; a face that belongs to
  someone else is not re-verified.
- **Enrolment is automatic.** Every session approved on a workflow with
  re-verification enabled is enrolled after approval; nothing in the app
  registers faces.
- **One sitting.** A failed match or liveness check starts a new challenge in
  place, with guidance and the remaining-attempts count. Network and capture
  errors offer **Try again** (re-running only the call that failed) and
  **Close**. A refused camera offers **Open Settings** first and **Try again**
  second, because a refused permission stays refused on Android. The close
  button (shown while it gets ready and during the face check) ends it with
  `CANCELLED`.
- **Back** while it gets ready, captures, uploads or decides ends it with
  `CANCELLED`. On the failure screen, back does what **Close** does and reports
  that error. **Removing the screen** mid-run reports `CANCELLED` once, and no
  call outlives the screen.
- **Rotation** never cancels and never repeats a call: a rotation mid-upload or
  mid-decision neither re-uploads nor completes twice. Mid-capture, a rotation
  restarts the camera for the same attempt.
- **"Don't keep activities"** reports `CANCELLED`, then starts a fresh run when
  the screen is shown again. Process death delivers nothing.
- The screen has no `language` parameter: it uses `client.config.language`.

**Results.** `onResult` fires exactly once, with one of:

| Result                                                                    | Meaning                                                                                                                                                                                                            |
| ------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Success: `ReVerifyResult.Verified(reVerificationId, originalSessionId, userId)` | Re-verified: matched to exactly one approved session in your organization under this workflow. `userId` is the user the email resolved to.                                                                   |
| Success: `ReVerifyResult.Failed(FailureReason.NotReVerified)`             | The user was recognized, but can't be re-verified for this workflow in your organization. Ends on the first occurrence.                                                                                            |
| Success: `ReVerifyResult.Failed(FailureReason.AttemptsExhausted)`         | The attempt budget is spent, usually because nobody was recognized. A recognized-but-ineligible user on the **final** allowed attempt is also reported here, because the server doesn't say why an attempt failed. |
| Success: `ReVerifyResult.Failed(FailureReason.NotEligible(reason))`       | Re-verification can't run at all. Ends immediately with no retry; never fixable by the applicant (reasons below).                                                                                                  |
| Success: `ReVerifyResult.Failed(FailureReason.Expired)`                   | The re-verification expired or had already ended before a decision. Show the screen again to start a new one.                                                                                                      |
| Failure: `DeepIDVException`                                               | An error the applicant closed on the screen's error screen, or a blank `email` (kind `VALIDATION`, ends immediately with no screen).                                                                               |
| Failure: `DeepIDVException`, kind `CANCELLED`                             | The close button or back was pressed, or the screen was removed, before an outcome.                                                                                                                                |

`FailureReason.NotEligible` carries a `ReVerifyResult.NotEligibleReason`:

| `NotEligibleReason`       | Meaning                                                                                                                                                                         |
| ------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `NOT_FOUND`               | The workflow doesn't exist for this API key's organization, or re-verification isn't available to the organization.                                                             |
| `DISABLED`                | The workflow is inactive, or re-verification is off on it.                                                                                                                      |
| `INSUFFICIENT_BALANCE`    | The organization's balance can't cover the check.                                                                                                                               |
| `NOT_AUTHORIZED`          | This API key can't use re-verification (for example, a sandbox key).                                                                                                            |
| `USER_NOT_FOUND`          | No user with this email exists in your organization. The SDK never creates one: check the email you passed.                                                                     |
| `NOT_PREVIOUSLY_VERIFIED` | The user exists, but has no verified session under this workflow to match against. A session approved only moments ago may land here briefly while it is prepared for matching. |

Members are added to `ReVerifyResult`, `FailureReason` and `NotEligibleReason`
in minor releases. Branch on the cases you need and send the rest to an
`else` branch. (An `else` on a `when` that lists every current case compiles
with a "redundant else" warning.)

**The screen renders nothing once `onResult` fires**, whether it reported a
success or a failure: no confirmation or failure screen, no Done button, and it
stops handling back. Remove it and show your own result screen, including your
own copy for each failure reason. `DeepIDVException.message` is a developer
string (it can carry raw server text); don't show it to applicants as-is.

## iGaming checks

Anti-cheat (face dedup + self-exclusion), VPN/proxy/Tor detection, and IP
jurisdiction eligibility are workflow-gated checks against a **verification
session your backend already created** (`POST /v1/sessions`, on a workflow with
the `anti-cheat` / `vpn-detection` / `ip-jurisdiction` step). The SDK only
checks against a session you supply; it never creates one.

### Headless

```kotlin
suspend fun screenPlayer(client: DeepIDVClient, sessionId: String, faceImage: File, publicIp: String) {
    val antiCheat = client.checkAntiCheat(sessionId = sessionId, image = FileInput.File(faceImage))
    if (antiCheat.isDuplicate) {
        // this face (or its linked identity) is already known: your policy call
    }

    val vpn = client.checkVPN(sessionId = sessionId, ipAddress = publicIp)
    val geo = client.checkIPJurisdiction(sessionId = sessionId, ipAddress = publicIp)
    Log.d("deepidv", "${vpn.verdict} ${geo.verdict}")
}
```

- **`checkAntiCheat(sessionId, image, deviceFingerprint)`**: face dedup ("has
  this face already signed up?"), self-exclusion, and multi-accounting
  linkage; enrolls the face on first sight. An image too large for the API's
  5 MB body limit is downscaled and re-encoded as JPEG; one that fits is sent
  unchanged.
- **`checkVPN(sessionId, ipAddress)`**: VPN / proxy / Tor detection.
- **`checkIPJurisdiction(sessionId, ipAddress)`**: IP jurisdiction eligibility.

The two IP checks are **headless-only, by design**: they take the IP address as
input, and a phone can't reliably know its own public IP. Supply it from your
backend (or your own IP-resolution call).

### Composable: `AntiCheatCheckScreen`

`AntiCheatCheckScreen(client, sessionId, deviceFingerprint, onResult, modifier)`
captures a face photo (with the same camera-permission handling as the other
screens) and runs the anti-cheat check, reporting the typed `AntiCheatResult`
through `onResult`:

```kotlin
@Composable
fun AntiCheatStep(client: DeepIDVClient, sessionId: String, onDone: (AntiCheatResult?) -> Unit) {
    val context = LocalContext.current
    val fingerprint = remember { DeviceFingerprint.current(context) }
    AntiCheatCheckScreen(
        client = client,
        sessionId = sessionId,
        deviceFingerprint = fingerprint, // optional
        onResult = { result ->
            result
                .onSuccess { verdict -> onDone(verdict) } // a duplicate is a success too
                .onFailure { error ->
                    // CANCELLED: pop the screen. Other errors offer Try again on screen.
                    if ((error as? DeepIDVException)?.kind == DeepIDVException.Kind.CANCELLED) onDone(null)
                }
        },
    )
}
```

- **`onResult` fires once per attempt, not once per screen.** A duplicate face
  is a **success**, not an error. A cancelled capture, a refused camera or a
  failed call is a failure, and **Try again** starts a fresh capture that
  reports again. Decide from the result: for example, close on a verdict, or on
  an error you won't retry.
- A refused camera reports `CAMERA_PERMISSION_DENIED` once; the failure screen
  offers **Open Settings** first and **Try again** second.
- **Back during the selfie camera** belongs to the capture: it reports a
  `CANCELLED` failure and shows the failure screen with **Try again**.
- **Removing the screen** before the attempt has reported, during the capture
  or while the photo is checked, stops the attempt and reports `CANCELLED`
  once; a late verdict is dropped. **Back while checking** does the same. The
  screen then goes blank (no error, no Try again) and stops handling back, so
  the next back press reaches your app. **Remove the screen when `onResult`
  reports `CANCELLED`.** A rotation never cancels, and a result already
  reported is never followed by `CANCELLED`.
- **Rotation** while checking keeps the same call in flight and never sends it
  twice; rotation mid-capture restarts the camera.
- The screen has no `language` parameter: it uses `client.config.language`.

### Guided flow: `igamingSessionId`

Pass `igamingSessionId` to `DeepIDVVerificationFlow` to run the anti-cheat check
between the **selfie** and **verify**. It **reuses the captured selfie**, with
no second capture. A `block` action ends the flow with kind
`ANTI_CHEAT_BLOCKED` (the server has already marked the session failed); every
other verdict rides `DeepIDVVerificationResult.antiCheat` for you to act on. A
session whose workflow has no anti-cheat step ends the flow with `CONFLICT`
and `ApiErrorCode.STEP_NOT_CONFIGURED`: the check is never silently skipped.

```kotlin
@Composable
fun GuidedWithAntiCheat(client: DeepIDVClient, igamingSessionId: String, onDone: () -> Unit) {
    DeepIDVVerificationFlow(client = client, igamingSessionId = igamingSessionId) { result ->
        result
            .onSuccess { outcome -> Log.d("deepidv", "anti-cheat action: ${outcome.antiCheat?.action}") }
            .onFailure { error ->
                if ((error as? DeepIDVException)?.kind == DeepIDVException.Kind.ANTI_CHEAT_BLOCKED) {
                    Log.i("deepidv", "blocked by anti-cheat")
                }
            }
        onDone()
    }
}
```

### Fail-soft semantics

Both check families are **fail-soft**: bad input, a terminal session, or an
internal server error all come back as a normal success, with
`verdict == Verdict.Unavailable` and `action == Action.Allow`, never a thrown
error. Besides network and key errors, three cases throw:

- A missing session (or one in another organization) fails with `NOT_FOUND`.
- A session whose workflow has no matching step (or no workflow at all) fails
  with `CONFLICT` and `apiCode == ApiErrorCode.STEP_NOT_CONFIGURED`. This is
  what the server sends today; the iOS README describes an older `UNAVAILABLE`
  answer.
- A blank `sessionId`, or an anti-cheat image the SDK can't read or shrink,
  fails with `VALIDATION` before any request is sent.

Both verdict types decode tolerantly, so a value this SDK version doesn't know
yet folds into `Unknown(raw)` rather than failing.

### Device fingerprints

`checkAntiCheat`'s optional `deviceFingerprint` feeds the backend's
multi-account linkage. Pass the SDK's standardized helper:

```kotlin
suspend fun checkWithFingerprint(
    client: DeepIDVClient,
    context: Context,
    sessionId: String,
    face: FileInput,
): AntiCheatResult {
    val fingerprint = withContext(Dispatchers.IO) { DeviceFingerprint.current(context) }
    return client.checkAntiCheat(sessionId = sessionId, image = face, deviceFingerprint = fingerprint)
}
```

`DeviceFingerprint.current(context)` is the SHA-256 of a fixed salt, your
app's package name and `ANDROID_ID`, formatted as a UUID, so the raw
`ANDROID_ID` is never exposed. It needs no permission and is per app and per
device. It survives a reinstall of the same app, resets on a factory reset, and
differs per user profile. Where `ANDROID_ID` is unusable, a random UUID is
minted once and kept in a file under `noBackupFilesDir`, so Auto Backup never
copies it to another device. That fallback value doesn't survive a reinstall.
The first call may read or write that file, so make it off the main thread if
that matters to you; later calls return a cached value.

It's a linkage _signal_, not security: the backend weighs it alongside the
face-dedup check. If you adopt it, declare **Device or other IDs** with the
**Fraud prevention, security, and compliance** purpose in your Play Data safety
form (see [Data safety](#data-safety)). The SDK never attaches it
automatically.

## Results & confidence scales

`scanDocument` returns a `DocumentScanResult` (OCR fields + the uploaded image
keys); `verifyIdentity` returns an `IdentityVerifyResult` (`verified`, the OCR
`document`, `faceDetection`, `faceMatch`, and `overallConfidence`, plus the
image keys). The liveness APIs return a `FaceLivenessResult` (`status`,
optional `confidence`, server-computed `passed`), and `DeepIDVVerificationFlow`
returns a `DeepIDVVerificationResult`: the `identity` result and the optional
`antiCheat` result (`null` when the flow ran without an `igamingSessionId`).

`checkAntiCheat` returns an `AntiCheatResult` (`verdict`: `Duplicate` /
`Unique` / `Unavailable` / `SelfExclusion` / `Unknown(raw)`, plus the policy
`action`: `Allow` / `Flag` / `ManualReview` / `Block` / `Unknown(raw)`, with
`isDuplicate` and `isBlocked` convenience flags). `checkVPN` and
`checkIPJurisdiction` both return an `IPCheckResult` (`verdict`: `Hit` /
`Clear` / `Unavailable` / `Unknown(raw)`, a raw `action` string, free-form
`evidence`, and an optional `escalation` when the workflow routes a hit to
manual handling instead of an outright block).

**Confidence scales differ by endpoint and are preserved as-is** (the SDK never
rescales): `DocumentScanResult.confidence` is **0–1**, while every confidence
on `IdentityVerifyResult` (document, face detection, face match, overall) and
`FaceLivenessResult.confidence` is **0–100**.

## Errors

Every failure is a `DeepIDVException`, with a `kind` that can grow in future
releases. A `when` over `kind` should end in an `else` branch:

```kotlin
fun react(error: DeepIDVException) {
    when (error.kind) {
        DeepIDVException.Kind.CANCELLED -> Unit
        DeepIDVException.Kind.NETWORK, DeepIDVException.Kind.TIMEOUT -> Log.i("deepidv", "try again later")
        else -> Log.w("deepidv", "deepidv error", error)
    }
}
```

The kinds are:

- HTTP/transport: `AUTHENTICATION`, `AUTHORIZATION`, `NOT_FOUND`, `VALIDATION`,
  `INSUFFICIENT_FUNDS`, `RATE_LIMIT`, `SERVICE_UNAVAILABLE`, `API`, `NETWORK`,
  `TIMEOUT`, `CONFLICT`.
- Capture: `CAMERA_PERMISSION_DENIED`, `CANCELLED`, `CAPTURE_FAILED`.
- iGaming: `ANTI_CHEAT_BLOCKED`: the guided flow's anti-cheat step returned
  `action == Block`, ending the flow. Only the guided flow produces this; the
  headless `checkAntiCheat` reports a block as a normal `AntiCheatResult`.

**`apiCode`.** When the server refuses a request it also says why in a
machine-readable code, exposed as `DeepIDVException.apiCode` (`ApiErrorCode?`),
for example `ApiErrorCode.SESSION_TERMINAL`, `SESSION_ALREADY_STARTED`,
`STEP_OUT_OF_ORDER`, `INVALID_MEDIA`, `INSUFFICIENT_FUNDS`. It is `null` for
transport, capture and other SDK-originated errors, and when the server sends
no code. `kind` tells you the class of error; `apiCode` tells you the exact
cause. A `CONFLICT` also carries `conflict` (`currentStep`, `stepId`,
`failureReason`), and a `RATE_LIMIT` carries `retryAfter`.

429, 5xx, network and timeout errors are retried with exponential backoff
(`maxRetries`); capture errors are never retried. API keys are redacted
everywhere: the full key is never logged or put in a `toString()`.

## Theming

Style the SDK's screens with your brand by wrapping any SDK screen in
`ProvideDeepIDVAppearance`; it reaches every screen that screen shows:

```kotlin
@Composable
fun BrandedVerification(client: DeepIDVClient, sessionId: String, onDone: () -> Unit) {
    ProvideDeepIDVAppearance(
        DeepIDVAppearance(
            accentColor = Color(0xFF4F46E5),
            fontFamily = FontFamily.Serif, // or your app's own FontFamily
            cornerRadius = 8.dp,
        ),
    ) {
        DeepIDVWorkflowScreen(client = client, sessionId = sessionId) { _ -> onDone() }
    }
}
```

Every option is optional: `accentColor`, `successColor`, `warningColor`,
`errorColor`, `fontFamily`, `headingFontFamily`, `cornerRadius` and
`colorScheme` (`DeepIDVColorScheme.SYSTEM`, `LIGHT` or `DARK`). Include the
500 and 600 weights in your `FontFamily`, which buttons and titles use. Text on
a color you set turns black or white, whichever reads. The camera screens are
always dark, and the document frame keeps its ID-card shape. The innermost
`ProvideDeepIDVAppearance` wins.

## Languages

The screens are in English, Spanish and French. By default they follow the
device (the first of the user's preferred languages the SDK has, or English),
even when your app lists only English. Set `DeepIDVConfig.language`
(`DeepIDVLanguage.ENGLISH`, `SPANISH`, `FRENCH`) to match an app with its own
language setting.

- The language is per client: each client's `language` applies only to that
  client's screens, and your app's own locale is untouched.
  `SelfieCaptureScreen` and `DocumentTypePicker` take no client, so pass the
  same value as their `language` parameter.
- If your build sets `androidResources.localeFilters` (or the older
  `resConfigs`), include `es` and `fr`. Otherwise the SDK falls back to English
  and logs a warning under the `DeepIDV` tag.
- If you set a language (in `DeepIDVConfig.language` or a screen's `language`)
  and ship an Android App Bundle, **turn off language splits**. Otherwise Play
  installs only the device's languages, the Spanish or French strings may be
  missing, and the SDK falls back to English with the same warning. In your
  app module:

  ```kotlin
  // app/build.gradle.kts
  android {
      bundle {
          language {
              enableSplit = false
          }
      }
  }
  ```

  Or request the language at runtime with Play Core's `SplitInstallManager`.
  Following the device language needs neither: Play always installs the
  device's languages.
- To change a string, define a string resource with the same `deepidv_*` name
  in your app; it overrides the SDK's own.

## Proxying through your backend

Don't ship your deepidv API key in the app. Point `baseUrl` at your own
backend and pass your app's own user token as `apiKey`; the SDK sends it as
`x-api-key` and appends paths such as `/v1/sessions/{id}/workflow` to
`baseUrl`. Your backend checks the user, adds your deepidv key and forwards
the request. Uploads go straight to presigned URLs. Forward
`POST /v1/sessions/{id}/id-capture/detect` too, or document recognition turns
itself off and capture falls back to on-device checks.

## Size and dependencies

- **`deepidv-core`**: `kotlinx-coroutines-core` (exposed as `api`),
  `kotlinx-serialization-json` and OkHttp.
- **`deepidv`** adds Compose `runtime`, `ui` and `foundation` (no Material),
  CameraX (`camera-core`, `camera-camera2`, `camera-lifecycle`,
  `camera-view`), `activity-compose`, the lifecycle Compose artifacts, and ML
  Kit face detection. No CameraX or ML Kit type appears in the SDK's public API.
- **ML Kit face detection is bundled**: it works offline and without Google
  Play services. In a universal APK it adds about **33 MB of native
  libraries across 4 ABIs**, plus about **4 MB of models**. Ship an Android
  App Bundle, or use ABI splits, so each device gets only its own ABI.
- `com.google.mlkit:face-detection` (with `common`, `vision-common` and
  `vision-interfaces`) pulls in more Google artifacts. Detection still runs
  offline and without Google Play services, but if you keep a dependency
  allow-list or ship without Google services, expect these:
  - `com.google.android.gms`: `play-services-mlkit-face-detection` (a thin
    client, not the unbundled model), `play-services-base`,
    `play-services-basement`, `play-services-tasks`
  - `com.google.android.datatransport`: `transport-api`,
    `transport-backend-cct`, `transport-runtime` (they carry ML Kit's
    diagnostics; see [Data safety](#data-safety))
  - `com.google.firebase`: `firebase-components`, `firebase-annotations`,
    `firebase-encoders`, `firebase-encoders-json`
- R8 and ProGuard: you add no rules. The SDK's own consumer rules, and those of
  its dependencies, are applied to your build.

## Android differences

The Android SDK has the same features as iOS 1.3.1. Where Android behaves
differently, it is on purpose:

- **Lifecycle.** Screens survive rotation without opening a session or sending
  a call twice. Leaving the workflow screen, the guided flow, or the liveness,
  re-verify or anti-cheat screen mid-run reports `CANCELLED` once, so
  `onResult` never goes silent there. `DocumentScannerScreen` and
  `SelfieCaptureScreen` report nothing when your app navigates away. Process
  death is not resumed for you: keep the session id and restart with
  `WorkflowSessionSource.Resume(sessionId)`.
- **Per-attempt results.** `CustomFaceLivenessScreen` and `AntiCheatCheckScreen`
  call `onResult` once per attempt. Removing either screen mid-attempt reports
  `CANCELLED` (iOS keeps the liveness attempt running, and reports nothing for
  anti-cheat), and so does back during a liveness attempt or while anti-cheat
  checks the photo. The screen then goes blank: remove it when `CANCELLED`
  arrives.
- **Back.** iOS has no system back. On Android, back cancels or closes as
  described for each screen above.
- **Language is per client** (and per screen for `SelfieCaptureScreen` and
  `DocumentTypePicker`). On iOS the last client created wins.
- **Re-verify camera refusal.** `ReVerifyScreen` offers **Open Settings** as
  well as **Try again**, because a refused permission stays refused on
  Android.
- **iGaming 409.** `checkAntiCheat`, `checkVPN`, `checkIPJurisdiction` and the
  guided flow report a 409 `STEP_NOT_CONFIGURED` as `CONFLICT` with
  `apiCode == ApiErrorCode.STEP_NOT_CONFIGURED`.
- **Lenient workflow decoding.** A malformed `failure` or `step_id` field in a
  workflow response is read as `null`. iOS throws.
- **Uploads.** Liveness and re-verification uploads use the SDK's upload
  timeout and retry server errors. iOS sends them once, without the upload
  timeout. What you see is the same.
- **Headless liveness.** `faceProbe` is `suspend`. `MovementReplayRecorder`
  comes from `client.makeMovementReplayRecorder()`, not a public constructor.
- **Re-verify** is a composable, `ReVerifyScreen`, instead of
  `client.makeReVerifyView`.
- **Device fingerprint** is derived from `ANDROID_ID` and your package name,
  instead of a random value in the keychain.
- **Center Stage** doesn't exist on Android, so there is nothing to turn off.
- **ML Kit** face detection is bundled (about 33 MB of native libraries across
  4 ABIs plus about 4 MB of models in a universal APK). iOS uses Apple's
  frameworks only.

## Development

Build and test with JDK 17 and the Android SDK:

```sh
export JAVA_HOME=/path/to/jdk-17 ANDROID_HOME=/path/to/android-sdk
./gradlew :deepidv-core:testDebugUnitTest :deepidv:testDebugUnitTest \
  :deepidv:lintDebug assembleRelease apiCheck
```

The public API is pinned in `deepidv-core/api/deepidv-core.api` and
`deepidv/api/deepidv.api`. `apiCheck` fails when the code drifts from them;
after an intended API change, run `./gradlew apiDump` and commit the dumps.

`tools/verify-publication.sh` publishes both artifacts to Maven Local and
checks every file and POM. Code follows the official Kotlin code style.

## License

The deepidv Android SDK is available under the [MIT License](LICENSE).
