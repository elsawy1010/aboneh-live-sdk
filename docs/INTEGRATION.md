# Aboneh Live — integration guide

Live video from a driver's phone to parents, inside the Aboneh app. The video is WebRTC; the SDK
hides it. You work with two things only: **one API call from your server** and **one Compose element
in the app**.

- Android, Kotlin, Jetpack Compose (a View-based API is also there if you need it)
- minSdk 24
- The SDK never sees your secret key. The app receives a short-lived token, a URL and the session
  fields.

## How it works

1. The parent taps "Watch live" in the Aboneh app.
2. **Your server** checks that this parent may watch this trip, then calls `createWatchRequest` with
   the secret key and how long this parent may watch (`maxMinutes`, default 60).
3. The service opens **this parent's session** and returns a view-only `viewerToken`, the media `url`
   and the session fields. **The countdown starts now**, at issuance, loading included.
4. The driver gets the request through your own notification channel (FCM), accepts, and your server
   calls `createDriverToken`. That opens the **driver session**: the room the camera publishes into.
5. The parent's app joins with the viewer token and sees the video. Any other parent of a student in
   the same car asks for their own session and joins the same room.
6. When a parent's time is up their session ends and their stream stops; everyone else keeps
   watching. The driver session closes by itself about 90 seconds after the last parent goes away,
   and the room is deleted. Every request is logged; no recording by default.

**Security rule:** the api key stays on your server. It must never be shipped inside the app.

## Two sessions, three different questions

| question | where the answer comes from |
|---|---|
| How long does **this parent** have left? | parent side `session.timer` (or `timerAsState()`) |
| Is the **driver's room** up, and is anyone watching? | driver side `session.viewers`, `session.state` |
| Is this parent's video showing? | parent side `session.hasVideo` |

- **Viewer session** (one per parent): starts the moment the token is issued and runs for the minutes
  you sent. `isSessionValid` is true while it runs, `remainingSeconds` ticks down, `isExpired` flips
  at the deadline. Asking again for the same parent returns the same session and the same deadline.
- **Driver session** (one per trip): has **no deadline**. Its timer reports `LIVE` with
  `isOpenEnded = true`; what matters is `viewers` (parents connected) and `state` (`PENDING` until
  someone is in the room, `LIVE` after that, `ENDED` once the room is gone).
- A `LIVE` driver session with `viewers == 0` is normal: the camera is publishing and no parent is
  connected yet. A parent who joins later gets their own session in the same room.
- **The driver cannot kick a parent or end a parent's session.** Parents leave on their own timer or
  when they close the screen; the driver's side only sees the viewer count go down.

## What your server decides

- Which parent may watch which trip or student. The service trusts your server on that.
- How long each parent may watch: pass `maxMinutes` per request (`0.5`–`240`, `0.5` = 30 seconds).
- How the driver is notified (FCM push from your side). If you prefer polling, call
  `listWatchRequests` with the trip id.

## Add the SDK to the app

Copy `aboneh-live-0.3.1.aar` into `app/libs/` and add to `app/build.gradle.kts`:

```kotlin
dependencies {
    implementation(files("libs/aboneh-live-0.3.1.aar"))
    implementation("io.livekit:livekit-android:2.31.0")     // the video engine the SDK wraps
    implementation("androidx.core:core-ktx:1.13.1")
    // Compose: you already have it in a Compose app; the SDK compiles against your version.
}
```

The SDK also publishes to Maven (`com.aboneh:live:0.3.1`) if you host an internal repository.
Requirements: `minSdk 24`, the `CAMERA` permission declared in the manifest, and an HTTPS service
URL (the camera and the socket both need a secure connection).

`0.2.0` is still published and unchanged: the same code compiles against it. Everything below that
is marked *(0.3.0)* or *(0.3.1)* is new.

## What changed in 0.3.1

Use `aboneh-live-0.3.1.aar` from `dist/`. Everything you wrote against `0.3.0` still compiles; `0.3.1`
only adds to it. What changed is how the session survives a second start:

- `start()` on the driver side and `join()` on the parent side can run again on the same screen.
  The SDK frees the video engine when the session stops or drops and re-creates it on the next
  start, so "Already initialized" no longer happens.
- If the previous broadcast ended or the token expired, `start()` / `join()` tear the stale
  session down first and start a new one instead of throwing.
- The driver's `endSessionForEveryone { }` now disconnects the driver's own session as well, and
  the server disconnects the parents before it deletes the room. It returns `true` when your
  server confirmed.
- `lastError` (`StateFlow<String?>`) on both sessions, and `tryStart(...)` / `tryJoin(...)` that
  return `false` instead of throwing. Show `lastError` to the driver instead of a silent screen.
- A parent who comes back from a screen lock or a renewed token calls `join()` again with the new
  token; no need to restart the app.

## Parent screen (Compose)

```kotlin
@Composable
fun ParentLiveScreen(tripId: String, onToken: suspend (String) -> LiveAnswer, onEnd: suspend (String) -> Unit) {
    val session = rememberAbonehViewerSession()          // leaves the room when the screen goes away
    val state by session.stateAsState()
    val hasVideo by session.hasVideoAsState()
    val timer by session.timerAsState()
    val left by session.remainingSecondsAsState()
    val scope = rememberCoroutineScope()
    var viewerId by remember { mutableStateOf<String?>(null) }

    Column {
        AbonehViewerSurface(
            session = session,
            modifier = Modifier.fillMaxWidth().aspectRatio(0.75f),
        ) {
            Text("Waiting for the driver to start...")   // shown until the first frame
        }
        Text("state: $state | video: $hasVideo | left: ${mmss(left)}")
        if (timer.isExpired) Text("Your session has ended.")

        Button(onClick = {
            scope.launch {
                val answer = onToken(tripId)              // your server -> createWatchRequest
                viewerId = answer.session.viewerId
                session.join(answer.url, answer.token, session = answer.session)
            }
        }) { Text("Watch") }

        Button(
            onClick = { scope.launch { session.endSession { onEnd(viewerId!!) } } },   // (0.3.0)
            enabled = timer.isSessionValid,
        ) { Text("Leave") }
    }
}
```

Joining before the driver starts is fine: the picture appears by itself on the first frame, and the
parent's countdown is already running because it started when the token was issued.

## Driver screen (Compose)

```kotlin
@Composable
fun DriverLiveScreen(tripId: String, onToken: suspend (String) -> LiveAnswer, onEnd: suspend () -> Unit) {
    val session = rememberAbonehDriverSession()          // stops the broadcast when the screen goes away
    val state by session.stateAsState()
    val viewers by session.viewersAsState()
    val scope = rememberCoroutineScope()

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            scope.launch {
                val answer = onToken(tripId)              // your server -> createDriverToken
                session.start(answer.url, answer.token, frontCamera = true, session = answer.session)
            }
        }
    }

    Column {
        AbonehDriverPreview(session, Modifier.fillMaxWidth().aspectRatio(0.75f))
        Text("state: $state | watching: $viewers")

        Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Start camera") }
        Button(onClick = { session.switchCamera() }) { Text("Front / back") }
        Button(
            onClick = { scope.launch { session.endSessionForEveryone { onEnd() } } },   // (0.3.0)
            enabled = state == LiveState.LIVE,
        ) { Text("Finish trip") }
        Button(onClick = { session.stop() }) { Text("Stop") }
    }
}
```

`start` throws `AbonehLiveException` when the camera permission is missing, the token is wrong or the
network is down. The microphone is never used.

## Session lifetime in the app *(0.3.0)*

**The parent's clock starts at token issuance.** The seconds spent connecting and buffering are
already counted, so a slow start eats into that parent's time. The server owns the deadline; the SDK
mirrors it, so the UI never depends on a webhook.

**The driver session has no clock.** It stays up while parents are watching. When the last parent's
session ends and nobody is in the room, the server waits about 90 seconds (configurable on the
server) and then deletes the room; the driver's app gets a disconnect and `state` becomes `ENDED`.

**Ending a parent's session early.** The parent tapped leave, or the screen closed:

```kotlin
session.endSession { myBackend.endAbonehViewerSession(tripId, viewerId) }
```

`myBackend.endAbonehViewerSession` is your own call (Firebase function, REST route) that reaches
Aboneh's `endSession` with the trip id **and** the viewer id. Only that parent stops; other parents
keep watching.

**Ending the driver session early.** The driver finished the trip and there is nobody left to watch:

```kotlin
session.endSessionForEveryone { myBackend.endAbonehDriverSession(tripId) }
```

That call has no viewer id: the room is deleted, every parent is disconnected, and the session log
says why.

**Driver closed the screen and opened it again.** Do not start a blind new session:

```kotlin
val info = myBackend.driverSessionInfo(tripId)        // -> Aboneh sessionInfo, no viewerId
when (info.state) {
    SessionState.LIVE, SessionState.PENDING -> session.start(url, token, session = info)  // same room
    else -> { /* the room is gone: ask the backend for a fresh token */ }
}
```

The same on the parent side: a parent coming back to the app should ask your backend
`sessionInfo(tripId, viewerId)` first. If their session is still live they get the same deadline and
just rejoin; if it ended they need a new one, and the answer will say so.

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
| `timerAsState()` *(0.3.0)* | `State<AbonehSessionTimer>`: `state`, `expiresAtMillis`, `remainingSeconds`, `isExpired`, `isSessionValid`, `isOpenEnded`, `isSessionOver` |
| `isSessionValidAsState()` / `isExpiredAsState()` / `remainingSecondsAsState()` *(0.3.0)* | the same values one by one, for a minimal recomposition |

Sessions, for both Compose and View code:

| call | notes |
|---|---|
| `AbonehViewerSession(context).join(url, token, session = info)` | suspend; view-only token; `info` optional |
| `AbonehViewerSession.endSession { ... }` *(0.3.0)* | suspend; ends **this parent's** session through your backend, then leaves |
| `AbonehViewerSession.leave()` | disconnect without telling the server |
| `AbonehViewerSession.applySession(info)` *(0.3.0)* | hand over a fresh server answer (foreground, re-check) |
| `AbonehDriverSession(context).start(url, token, frontCamera = true, session = info)` | suspend; needs `CAMERA` |
| `AbonehDriverSession.switchCamera()` / `stop()` | |
| `AbonehDriverSession.endSessionForEveryone { ... }` *(0.3.0)* | suspend; ends the driver session through your backend, then stops |
| `AbonehDriverSession.applySession(info)` *(0.3.0)* | same as the viewer side |
| `state` | `StateFlow<LiveState>`: `IDLE`, `CONNECTING`, `LIVE`, `ENDED`, `ERROR` |
| `timer` *(0.3.0)* | `StateFlow<AbonehSessionTimer>` |

Building the session info from your backend's JSON:

```kotlin
val info = AbonehSessionInfo.fromJson(jsonFromMyBackend)   // accepts the raw API answer as-is
```

## View-based apps

If a screen is still XML, the same sessions work with `AbonehVideoView`:

```kotlin
val session = AbonehViewerSession(context)
session.attach(binding.video)                 // AbonehVideoView in the layout
lifecycleScope.launch { session.join(url, token, session = info) }
```

## Your server (Node + TypeScript)

`examples/server-node-ts/` has a typed client for the callable API:

```ts
import { createLive, requestWatch, driverToken, endSession, sessionInfo } from './live.js';

const live = createLive({ url: process.env.ABONEH_LIVE_URL!, apiKey: process.env.ABONEH_LIVE_KEY! });

// 1) parent tapped "Watch live" (after your own permission check), 20 minutes for this parent
const watch = await requestWatch(live, tripId, driverId, parentId, studentId, { maxMinutes: 20 });
return { url: watch.url, token: watch.viewerToken, session: watch };   // to the parent's app

// 2) driver accepted the request
const driver = await driverToken(live, tripId, driverId, driverName);
return { url: driver.url, token: driver.token, session: driver };      // to the driver's app

// 3) that parent left
await endSession(live, tripId, { viewerId: parentId, reason: 'parent-left' });

// 4) driver finished the trip: closes the room for everyone
await endSession(live, tripId, { reason: 'driver-finished' });

// 5) app back in the foreground
const info = await sessionInfo(live, tripId, parentId);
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
| `maxMinutes must be between 0.5 and 240` | the length you asked for is out of range |
| `CAMERA permission is not granted` | request the camera permission before `start` |
| `Could not join the stream` | the session already ended, or a token from an older session. Ask your backend for the current session |
| `Could not start the broadcast` | session ended, camera busy, or no network |

## Limits of this version

- Watch requests and sessions live in the service's memory: a restart clears them. Sessions,
  deadlines and the closed-room list live there too, so a restart in the middle of a session ends it.
  Keep this in mind for long trips; the fix is a small persistent store.
- No video recording yet (admin-only recording is a planned next step).
- No iOS SDK yet.
