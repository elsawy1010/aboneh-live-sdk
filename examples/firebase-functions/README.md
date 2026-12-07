# Aboneh Live — Firebase Functions v2 wrapper

A callable function your app can call, which calls the Aboneh Live API with the api key. The key
lives in Secret Manager, never in code and never in the app.

| File | What |
|---|---|
| `src/abonehLive.ts` | The `onCall` function, `callAbonehLive()` and the `authorize()` hook for your permission checks. |
| `src/index.ts` | `export { abonehLive }` for the functions entry point. |

## Setup

```bash
firebase functions:secrets:set ABONEH_LIVE_KEY   # paste the api key when asked
npm --prefix functions install
firebase deploy --only functions:abonehLive
```

Node 20, `firebase-functions` v6 (the v2 API). `ABONEH_LIVE_URL` overrides the service address.

## From the app

```kotlin
Firebase.functions("europe-west1").getHttpsCallable("abonehLive")
    .call(mapOf("name" to "createWatchRequest",
                "data" to mapOf("tripId" to tripId, "driverId" to driverId, "viewerId" to parentId)))
```

The answer arrives in `result.data` as `{ viewerToken, url, room, ... }`. Service errors come back as
`HttpsError` codes (`unauthenticated`, `invalid-argument`, `not-found`, `internal`).

Full guide: `docs/FIREBASE.pdf` in this repository.
