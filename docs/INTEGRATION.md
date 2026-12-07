# Aboneh Live — integration guide

Live video from a driver's phone to parents, inside the Aboneh app. The video is WebRTC; the SDK
hides it. You work with two things only: **one API call from your server** and **one Compose
element in the app**.

- Android, Kotlin, Jetpack Compose (a View-based API is also there if you need it)
- minSdk 24
- The SDK never sees your secret key. The app receives a short-lived token and a URL.

## How it works

1. The parent taps "Watch live" in the Aboneh app.
2. **Your server** checks that this parent may watch this trip, then calls `createWatchRequest`
   with the secret key.
3. The service logs the request and returns a `viewerToken` (view-only, 10 minutes) plus the media
   `url`. Your server sends both to the parent's app.
4. The driver gets the request through your own notification channel (FCM), accepts, and your
   server calls `createDriverToken`. The app starts publishing the camera.
5. The parent's app joins with the viewer token and sees the video. Any other parent of a student
   in the same car joins the same room the same way.
6. Every request is logged (who asked, which driver, which trip, which student). No recording by
   default.

**Security rule:** the api key stays on your server. It must never be shipped inside the app.

## What your server decides

- Which parent may watch which trip or student. The service trusts your server on that.
- How the driver is notified (FCM push from your side). If you prefer polling, call
  `listWatchRequests` with the trip id.

## Add the SDK to the app

Copy `aboneh-live-0.2.0.aar` into `app/libs/` and add to `app/build.gradle.kts`:

```kotlin
dependencies {
    implementation(files("libs/aboneh-live-0.2.0.aar"))
    implementation("io.livekit:livekit-android:2.31.0")     // the video engine the SDK wraps
    implementation("androidx.core:core-ktx:1.13.1")
    // Compose: you already have it in a Compose app; the SDK compiles against your version.
}
```

The SDK also publishes to Maven (`com.aboneh:live:0.2.0`) if you host an internal repository.
Requirements: `minSdk 24`, the `CAMERA` permission declared in the manifest, and an HTTPS service
URL (the camera and the socket both need a secure connection).

## Driver screen (Compose)

```kotlin
@Composable
fun DriverLiveScreen(tripId: String, onToken: suspend (String) -> Pair<String, String>) {
    val session = rememberAbonehDriverSession()          // stops the broadcast when the screen goes away
    val state by session.stateAsState()
    val viewers by session.viewersAsState()
    val scope = rememberCoroutineScope()

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            scope.launch {
                val (url, token) = onToken(tripId)        // your server -> createDriverToken
                session.start(url, token, frontCamera = true)
            }
        }
    }

    Column {
        AbonehDriverPreview(session, Modifier.fillMaxWidth().aspectRatio(0.75f))
        Text("state: $state, watching: $viewers")
        Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Start camera") }
        Button(onClick = { session.switchCamera() }) { Text("Front / back") }
        Button(onClick = { session.stop() }) { Text("Stop") }
    }
}
```

`start` throws `AbonehLiveException` when the camera permission is missing, the token is wrong or
the network is down. The microphone is never used.

## Parent screen (Compose)

```kotlin
@Composable
fun ParentLiveScreen(tripId: String, onToken: suspend (String) -> Pair<String, String>) {
    val session = rememberAbonehViewerSession()          // leaves the room when the screen goes away
    val state by session.stateAsState()
    val hasVideo by session.hasVideoAsState()
    val scope = rememberCoroutineScope()

    Column {
        AbonehViewerSurface(
            session = session,
            modifier = Modifier.fillMaxWidth().aspectRatio(0.75f),
        ) {
            Text("Waiting for the driver to start...")   // shown until the first frame
        }
        Text("state: $state, video: $hasVideo")
        Button(onClick = {
            scope.launch {
                val (url, token) = onToken(tripId)          // your server -> createWatchRequest
                session.join(url, token)
            }
        }) { Text("Watch") }
        Button(onClick = { session.leave() }) { Text("Leave") }
    }
}
```

Joining before the driver starts is fine: the picture appears by itself on the first frame.

## The SDK surface

| Compose | What it does |
|---|---|
| `rememberAbonehViewerSession()` | creates a parent session, leaves the room on dispose |
| `rememberAbonehDriverSession()` | creates a driver session, stops the broadcast on dispose |
| `AbonehViewerVideo(session, modifier, mirror)` | the driver's video as a Compose element |
| `AbonehViewerSurface(session, modifier, mirror, placeholder)` | video plus a placeholder until the first frame |
| `AbonehDriverPreview(session, modifier, mirror)` | the driver's own camera |
| `AbonehViewerSession.stateAsState()` / `hasVideoAsState()` / `participantsAsState()` | `State<...>` you read in composition |
| `AbonehDriverSession.stateAsState()` / `viewersAsState()` / `frontCameraAsState()` | same, driver side |

Sessions, for both Compose and View code:

| call | notes |
|---|---|
| `AbonehViewerSession(context).join(url, token)` | suspend; view-only token |
| `AbonehViewerSession.leave()` | disconnect |
| `AbonehDriverSession(context).start(url, token, frontCamera = true)` | suspend; needs `CAMERA` |
| `AbonehDriverSession.switchCamera()` / `stop()` | |
| `state` | `StateFlow<LiveState>`: `IDLE`, `CONNECTING`, `LIVE`, `ENDED`, `ERROR` |

## View-based apps

If a screen is still XML, the same sessions work with `AbonehVideoView`:

```kotlin
val session = AbonehViewerSession(context)
session.attach(binding.video)                 // AbonehVideoView in the layout
lifecycleScope.launch { session.join(url, token) }
```

## Your server (Node + TypeScript)

`examples/server-node-ts/` has a typed client for the callable API:

```ts
import { createLive, requestWatch, driverToken } from './live.js';

const live = createLive({ url: process.env.ABONEH_LIVE_URL!, apiKey: process.env.ABONEH_LIVE_KEY! });

// 1) parent tapped "Watch live" (after your own permission check)
const watch = await requestWatch(live, tripId, driverId, parentId, studentId);
return { url: watch.url, token: watch.viewerToken };     // to the parent's app

// 2) driver accepted the request
const driver = await driverToken(live, tripId, driverId, driverName);
return { url: driver.url, token: driver.token };         // to the driver's app
```

The whole API is one endpoint: `POST {url}/call` with `{ "name": ..., "data": ... }`. See `API.md`.

## Running it

- The service runs on a server managed by the service owner (LiveKit for the media plus the API).
  The `url` comes back in every answer, so you never hardcode it.
- A valid HTTPS certificate is required.
- Open to the internet: the service's HTTPS port, `7881/tcp` and `7882/udp` for the media.
- Default quality is 540p (4:3) and drops automatically on weak networks.

## Common errors

| Message | Cause |
|---|---|
| `invalid key` / `UNAUTHENTICATED` | wrong or missing api key |
| `missing: viewerId` / `INVALID_ARGUMENT` | a required field is missing |
| `CAMERA permission is not granted` | request the camera permission before `start` |
| `Could not join the stream` | token expired (10 minutes for viewers) or wrong trip. Ask for a new one |
| `Could not start the broadcast` | token expired (1 hour for drivers), camera busy, or no network |

## Limits of this version

- Watch requests live in the service's memory: a restart clears them. They are meant to be short-lived.
- No video recording yet (admin-only recording is a planned next step).
- No iOS SDK yet.
