# aboneh-live-sdk

Live camera from a driver's phone to parents inside the Aboneh app (WebRTC). Android, Kotlin,
Jetpack Compose.

| Folder | What |
|---|---|
| `sdk/` | Android SDK `aboneh-live` (Compose surface plus the same sessions for View screens) and two samples: `sample-compose` (Compose only) and `sample` (Views). Build with Gradle 8.7, JDK 17, Android SDK 34: `:aboneh-live:assembleRelease`. |
| `dist/` | Prebuilt `aboneh-live-0.2.0.aar`. |
| `docs/` | `INTEGRATION.md` / `INTEGRATION.pdf`, `API.md` / `API.pdf` and `FIREBASE.md` / `FIREBASE.pdf` in English. |
| `examples/` | `server-node-ts/` typed client for the callable API, `firebase-functions/` (Firebase Functions v2 callable wrapper), `server-node/`, `server-php/` and `android/` (Compose and View screens). |

Your server calls the live service with a secret api key and hands short-lived tokens to the app.
The key never goes inside the app. Service address and key are provided by the service owner; the
samples use the placeholder `https://live.example.com`.

## What changed in 0.2.0

- **Compose first:** `rememberAbonehViewerSession()`, `AbonehViewerVideo`, `AbonehViewerSurface`,
  `AbonehDriverPreview` and `State` helpers. No XML needed; the View API still works.
- **Callable API:** one endpoint, `POST {url}/call` with `{ "name": ..., "data": ... }`, plus a typed
  TypeScript client in `examples/server-node-ts/`. The REST routes remain.
- **English docs:** integration guide and API reference in English, with PDFs.
- **Firebase Functions v2:** `examples/firebase-functions/` — an `onCall` wrapper that proxies to the
  callable API with the key from Secret Manager, and `docs/FIREBASE.pdf` for the setup.

No secrets are in this repository.
