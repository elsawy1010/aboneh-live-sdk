# aboneh-live-sdk

Live camera from a driver's phone to parents inside the Aboneh app (WebRTC). Android, Kotlin,
Jetpack Compose.

| Folder | What |
|---|---|
| `sdk/` | Android SDK `aboneh-live` (Compose surface plus the same sessions for View screens) and two samples: `sample-compose` (Compose only) and `sample` (Views). Build with Gradle 8.7, JDK 17, Android SDK 34: `:aboneh-live:assembleRelease`. |
| `dist/` | Prebuilt `aboneh-live-0.3.1.aar` (and the unchanged `aboneh-live-0.3.0.aar` and `aboneh-live-0.2.0.aar`). |
| `docs/` | `INTEGRATION.md` / `INTEGRATION.pdf`, `API.md` / `API.pdf` and `FIREBASE.md` / `FIREBASE.pdf` in English. |
| `examples/` | `server-node-ts/` typed client for the callable API, `firebase-functions/` (Firebase Functions v2 callable wrapper), `server-node/`, `server-php/` and `android/` (Compose and View screens). |

Your server calls the live service with a secret api key and hands short-lived tokens to the app.
The key never goes inside the app. Service address and key are provided by the service owner; the
samples use the placeholder `https://live.example.com`.

## What changed in 0.3.1

A second broadcast on the same screen no longer dies with "Could not start the broadcast:
Already initialized", and a parent's screen recovers on its own after a screen lock or an expired
token.

- **The video engine is released and re-created per session.** `AbonehVideoView` frees the WebRTC
  renderer when a session stops or disconnects, and re-attaches its `TextureView` before the next
  start. `start()` / `join()` can therefore run again on the same screen; nothing changes on your
  side.
- **`start()` / `join()` clean up the old session first.** If the previous broadcast ended or the
  token expired, the call tears the stale session down and starts a new one instead of throwing.
- **The driver's `endSessionForEveryone { }` now disconnects the driver too** (previously it only
  told the server), and the server disconnects the parents before it deletes the room. It returns
  `true` when your server confirmed the call.
- **`lastError`** (`StateFlow<String?>`) on both sessions, and **`tryStart(...)` / `tryJoin(...)`**
  that return `false` instead of throwing, with the reason in `lastError`.
- When the room drops, the viewer clears the last frame and the state reports it instead of leaving
  a frozen picture.

`0.3.0` and `0.2.0` stay published and unchanged.

## What changed in 0.3.0

Sessions now have a lifecycle the server enforces, and there are two of them:

- **Viewer session (one per parent).** `createWatchRequest` takes `maxMinutes` (0.5-240, default 60)
  and the countdown starts the moment the token is issued, loading included. Asking again for the
  same parent returns the same session and the same deadline. It ends at the deadline, when the
  parent ends it, or when the driver session closes.
- **Driver session (one per trip).** No time cap: it stays up while parents are watching and the
  server deletes the room about 90 seconds after the last of them goes away.
- **New callables:** `sessionInfo` (with or without a `viewerId`) and `endSession` (with a `viewerId`
  it ends only that parent's session; without one it closes the room for everyone). Every answer
  carries the session fields: `sessionId`, `room`, `state`, `expiresAt`, `expiresAtMillis`,
  `remainingSeconds`, `endedReason`, `participants`.
- **A closed session cannot be reopened:** each driver session gets its own room name, and a stale
  token that recreates a closed room gets it deleted again.
- **SDK 0.3.0:** `timer` / `timerAsState()` with `isSessionValid`, `isExpired`, `remainingSeconds`,
  `isOpenEnded`; `AbonehViewerSession.endSession { }` for a parent leaving;
  `AbonehDriverSession.endSessionForEveryone { }` for the driver finishing the trip;
  `applySession(info)` for a foreground re-check; `AbonehSessionInfo.fromJson(json)` to build the
  session from your backend's answer. `0.2.0` stays published and unchanged.

## What changed in 0.2.0

- **Compose first:** `rememberAbonehViewerSession()`, `AbonehViewerVideo`, `AbonehViewerSurface`,
  `AbonehDriverPreview` and `State` helpers. No XML needed; the View API still works.
- **Callable API:** one endpoint, `POST {url}/call` with `{ "name": ..., "data": ... }`, plus a typed
  TypeScript client in `examples/server-node-ts/`. The REST routes remain.
- **English docs:** integration guide and API reference in English, with PDFs.
- **Firebase Functions v2:** `examples/firebase-functions/` — an `onCall` wrapper that proxies to the
  callable API with the key from Secret Manager, and `docs/FIREBASE.pdf` for the setup.

No secrets are in this repository.
