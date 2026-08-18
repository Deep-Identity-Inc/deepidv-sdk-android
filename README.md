# deepidv Android SDK

Identity verification for Android: read an ID document, match it against a
selfie, or drop in the whole guided flow as a single composable.

## Requirements

- `minSdk` 24
- Kotlin, and Jetpack Compose for the UI screens
- The host app declares the camera permission — the SDK does not add it to your
  manifest for you:

```xml
<uses-permission android:name="android.permission.CAMERA" />
```

- Apps depending on `:deepidv` must enable core library desugaring. The face
  liveness detector's credential types are built on `java.time`, which the
  platform only ships from API 26; desugaring is what keeps `minSdk` 24 working
  below that, and a library cannot enable it on an app's behalf:

```kotlin
android {
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
```

`:deepidv-core` on its own needs neither the permission nor desugaring.

## Install

The SDK ships as two modules. Depend on `:deepidv` for the screens; it brings
`:deepidv-core` with it. If you only need the headless API, depend on
`:deepidv-core` alone and skip Compose entirely.

```kotlin
dependencies {
    implementation(project(":deepidv"))
}
```

Maven publishing is not set up yet.

## Getting started

Build one client and keep it. It is immutable, takes no `Context`, and is safe to
share across coroutines.

```kotlin
val client = DeepIDVClient(apiKey = "sk_live_…")
```

For anything beyond the defaults, pass a config:

```kotlin
val client = DeepIDVClient(
    DeepIDVConfig(
        apiKey = "sk_live_…",
        baseUrl = "https://api.deepidv.com",
        timeout = 30.seconds,
        maxRetries = 3,
    ),
)
```

## Headless

Both methods upload their images through a presigned URL first and return the
S3 keys on the result, so the same photo never has to be uploaded twice.

```kotlin
val scan = client.scanDocument(
    front = FileInput.Bytes(frontJpeg),
    back = FileInput.Bytes(backJpeg),   // omit for a passport
    type = DocumentType.ID_CARD,
)
println("${scan.fullName} · ${scan.documentNumber} · ${scan.confidence}")  // confidence is 0–1
```

```kotlin
val verified = client.verifyIdentity(
    documentFront = FileInput.Bytes(frontJpeg),
    documentBack = FileInput.Bytes(backJpeg),
    selfie = FileInput.Bytes(selfieJpeg),
    type = DocumentType.ID_CARD,
)
println(verified.verified)
println(verified.faceMatch.confidence)   // 0–100 here, unlike the scan above
```

The two endpoints report confidence on different scales. The SDK passes both
through exactly as the API sends them rather than normalising one to match the
other, so a number can always be traced back to a response.

Only the document front is read. A back image is uploaded so its key exists on
the result, but it is never sent to either endpoint.

`FileInput` accepts raw bytes, a `File`, a `content://` URI with its resolver, or
base64 (with or without a `data:` prefix). Anything unreadable fails as a
`VALIDATION` error before a single request is sent.

## Screens

Scan a document, camera and guidance included:

```kotlin
DocumentScannerScreen(
    client = client,
    documentType = DocumentType.ID_CARD,
    onResult = { result ->
        result
            .onSuccess { scan -> navigateOn(scan) }
            .onFailure { error -> showError(error) }
    },
)
```

Take a selfie on its own — no client needed, since a selfie by itself is not
something the API has an opinion about:

```kotlin
SelfieCaptureScreen(onResult = { result -> result.onSuccess { selfie -> … } })
```

Ask which document is about to be scanned:

```kotlin
DocumentTypePicker(onSelect = { type -> … })
```

Or run the whole thing — picker, document, selfie, liveness, verification — as
one composable:

```kotlin
DeepIDVVerificationFlow(
    client = client,
    onResult = { result ->
        result.onSuccess { verification ->
            verification.identity          // the document and face verdict
            verification.liveness          // null when the liveness step was skipped
        }
    },
)
```

Each screen calls `onResult` **at most once** per instance.

## Face liveness

A short on-device challenge that tells a real face from a photograph or a screen,
run by AWS Rekognition Face Liveness through the Amplify UI detector.

There is **no AWS setup in your app**: no Cognito identity pool, no
`Amplify.configure()`, no `amplifyconfiguration.json`, no auth plugin. The SDK
opens a session through the deepidv API, which vends the short-lived credentials
the challenge streams with, and reads the verdict back the same way. Your API key
is all it needs.

```kotlin
FaceLivenessScreen(
    client = client,
    confidenceThreshold = 90,   // optional; 1–100, server default is 80
    onResult = { result ->
        result
            .onSuccess { liveness ->
                if (liveness.passed) proceed() else offerAnotherRoute(liveness)
            }
            .onFailure { error -> showError(error) }
    },
)
```

`FaceLivenessResult` carries `status`, a `confidence` on a 0–100 scale, and
`passed`. **`passed` is decided by the server**, never recomputed on the device.

A check that runs to completion and decides the face was not live is a
**success** carrying `passed == false` — not a failure. `onResult` fails only
when there is no verdict at all: camera access refused, the person backed out, or
the session or the provider broke. Offering "Try again" re-arms `onResult`, and
every attempt opens a session of its own.

In the guided flow the check runs between the selfie and the verification:

```kotlin
DeepIDVVerificationFlow(
    client = client,
    onResult = { result -> … },
    includeLiveness = true,     // the default; false skips the step
    confidenceThreshold = 90,   // optional, as above
)
```

A pass advances on its own. A verdict that did not pass keeps the person on the
step with **Try again** and **Continue anyway** — continuing carries
`passed == false` through to `DeepIDVVerificationResult.liveness`, which is where
you decide what it means. Anything that fails outright ends the flow.
`includeLiveness = false` leaves `liveness` as `null`.

## Using the screens from a View-based app

No `Fragment` or `View` wrappers are shipped. A `ComposeView` is all it takes:

```kotlin
class VerifyActivity : AppCompatActivity() {
    private val client = DeepIDVClient(apiKey = BuildConfig.DEEPIDV_API_KEY)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(
            ComposeView(this).apply {
                setContent {
                    DeepIDVVerificationFlow(
                        client = client,
                        onResult = { result -> handle(result) },
                    )
                }
            },
        )
    }
}
```

## Camera and permissions

The capture screens and the liveness check all ask for `CAMERA` themselves. What
happens next:

| What the person does | What you get |
|---|---|
| Grants access | Capture proceeds |
| Refuses | `onResult` fires with `CAMERA_PERMISSION_DENIED`, and the screen offers a link into system settings |
| Presses back or the close button | `onResult` fires with `CANCELLED` |
| Nothing — the host navigates away | The camera stops and `onResult` does **not** fire |

Capture is automatic: the screen watches for a document that is framed, sharp and
still, and fires the shutter itself. If it cannot get a lock within eight
seconds, a manual shutter button appears that bypasses every check.

Uploaded images are always turned upright, bounded to 2000 px on the longest
edge, and re-encoded as JPEG.

## Errors

Every failure is a `DeepIDVException` carrying a `kind`:

| Kind | Means |
|---|---|
| `VALIDATION` | The request or a caller input was rejected. Not retryable |
| `AUTHENTICATION` | The API key was missing, malformed or rejected |
| `INSUFFICIENT_FUNDS` | The funds or subscription check failed |
| `AUTHORIZATION` | Authenticated, but not allowed to do this |
| `NOT_FOUND` | No such resource |
| `CONFLICT` | Workflow progression conflict |
| `RATE_LIMIT` | Throttled; see `retryAfter` |
| `SERVICE_UNAVAILABLE` | Temporarily down |
| `API` | Any other API error, including a response that would not decode |
| `NETWORK` | Transport-level failure |
| `TIMEOUT` | The request window elapsed |
| `CAMERA_PERMISSION_DENIED` | Camera access was refused |
| `CANCELLED` | The person backed out |
| `CAPTURE_FAILED` | The camera produced no usable image |
| `FACE_LIVENESS_PROVIDER_ERROR` | The liveness provider failed on its own terms — the face never matched the oval, the session timed out, the stream dropped. Not retryable; `cause` is kept |

Opening a liveness session is billed per use, so it is the one call that can come
back `INSUFFICIENT_FUNDS`.

Retryable failures (`RATE_LIMIT`, `SERVICE_UNAVAILABLE`, `NETWORK`, `TIMEOUT`,
5xx) are already retried with exponential backoff before they reach you.
