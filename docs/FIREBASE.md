# Firebase Functions v2 wrapper

Your app talks to a callable function; the function talks to Aboneh Live with the api key. The key
lives in Secret Manager, never in code, and the app never sees it.

- `functions/src/abonehLive.ts` — the callable plus `callAbonehLive()`, the plain helper
- `functions/src/index.ts` — `export { abonehLive }`

```ts
// functions/src/abonehLive.ts (the important part)
export const abonehLive = onCall(
  { region: 'europe-west1', secrets: [abonehLiveKey], timeoutSeconds: 30, memory: '256MiB' },
  async (request: CallableRequest<AbonehLiveRequest>) => {
    if (!request.auth) throw new HttpsError('unauthenticated', 'Sign in before calling abonehLive');

    const name = String(request.data?.name ?? '');
    if (!FUNCTIONS.includes(name as CallableName)) {
      throw new HttpsError('invalid-argument', 'unknown function: ' + name);
    }
    const data = request.data?.data ?? {};

    await authorize(name as CallableName, data, request);   // your permission checks
    return callAbonehLive(name as CallableName, data);      // POST /call, result passed back
  },
);
```

## What the wrapper does

- Accepts `{ name, data }` from the app, where `name` is one of `createWatchRequest`,
  `listWatchRequests`, `createDriverToken`, `sessionInfo`, `endSession`, `getServiceInfo`.
- Calls `POST {service}/call` with the api key from Secret Manager and returns the service's
  `result` unchanged.
- Turns the service's error status into the matching `HttpsError`, so the app gets a normal
  callable error instead of a raw HTTP failure.

## Setup

Node 20, `firebase-functions` v6 (v2 API). From the folder that holds `firebase.json`:

```bash
# 1) put the api key in Secret Manager (paste it when asked; it is never written to a file)
firebase functions:secrets:set ABONEH_LIVE_KEY

# 2) install and deploy the callable
npm --prefix functions install
firebase deploy --only functions:abonehLive
```

Set `ABONEH_LIVE_URL` to the service address you were given. It is never committed to the
repository: put it in `functions/.env`, which Firebase loads at deploy time.

```bash
echo 'ABONEH_LIVE_URL=https://your-service-host' > functions/.env
```

`package.json` for the functions folder:

```json
{
  "engines": { "node": "20" },
  "main": "lib/index.js",
  "dependencies": { "firebase-functions": "^6.1.0", "firebase-admin": "^13.0.0" },
  "devDependencies": { "typescript": "^5.6.0" }
}
```

## From the app

```kotlin
// Android (Kotlin): Firebase SDK
val functions = Firebase.functions("europe-west1")
functions.getHttpsCallable("abonehLive")
    .call(mapOf("name" to "createWatchRequest",
                "data" to mapOf("tripId" to tripId, "driverId" to driverId, "viewerId" to parentId)))
    .addOnSuccessListener { result ->
        val answer = result.data as Map<*, *>      // { viewerToken, url, room, ... }
    }
    .addOnFailureListener { e -> /* FirebaseFunctionsException: code + message */ }
```

```ts
// Web / Node client, if you need it
import { getFunctions, httpsCallable } from 'firebase/functions';
const abonehLive = httpsCallable(getFunctions(app, 'europe-west1'), 'abonehLive');
const { data } = await abonehLive({ name: 'createWatchRequest', data: { tripId, driverId, viewerId } });
```

Note the nesting: the callable takes one object with `name` and `data`, and the callable's own
answer arrives in `result.data`.

## Session control from the app

There are two sessions behind this wrapper: **one per parent** (its clock starts the moment the token
is issued and runs for the minutes you send) and **one per trip for the driver** (no clock; it lives
while parents are watching and closes about 90 seconds after the last one goes away).

The parent's length is one field on the watch request:

```kotlin
functions.getHttpsCallable("abonehLive").call(
    mapOf("name" to "createWatchRequest",
          "data" to mapOf("tripId" to tripId, "driverId" to driverId,
                          "viewerId" to parentId, "maxMinutes" to 20))
)
// the answer carries kind, sessionId, viewerId, expiresAt, expiresAtMillis, remainingSeconds, ...
// hand it straight to the SDK: AbonehSessionInfo.fromJson(answerJson)
```

A parent leaves (their session ends, everyone else keeps watching):

```kotlin
functions.getHttpsCallable("abonehLive").call(
    mapOf("name" to "endSession",
          "data" to mapOf("tripId" to tripId, "viewerId" to parentId, "reason" to "parent-left"))
)
// -> { ended: true, kind: "viewer", sessionId, room, viewerId, reason, endedAt }
```

The driver finishes the trip (no `viewerId`: the room is deleted and every parent is disconnected):

```kotlin
functions.getHttpsCallable("abonehLive").call(
    mapOf("name" to "endSession",
          "data" to mapOf("tripId" to tripId, "reason" to "driver-finished"))
)
// -> { ended: true, kind: "driver", sessionId, room, reason, endedAt, roomDeleted: true }
```

When an app comes back to the foreground, ask before starting or joining anything new:

```kotlin
// driver: is the room still up?
functions.getHttpsCallable("abonehLive").call(
    mapOf("name" to "sessionInfo", "data" to mapOf("tripId" to tripId))
)
// -> { kind: "driver", state: "live" | "pending" | "ended" | "none", viewerSessions, viewersInRoom, ... }

// parent: does my own session still have time?
functions.getHttpsCallable("abonehLive").call(
    mapOf("name" to "sessionInfo", "data" to mapOf("tripId" to tripId, "viewerId" to parentId))
)
// -> { kind: "viewer", state: "live" | "ended", remainingSeconds, driverState, ... }
```

Put both `endSession` shapes behind your own rules in `authorize()`: a parent may end only their own
session, and only that trip's driver (or an admin) may end the driver session.

## Errors

| service status | HttpsError code |
|---|---|
| `UNAUTHENTICATED` | `unauthenticated` |
| `INVALID_ARGUMENT` | `invalid-argument` |
| `NOT_FOUND` | `not-found` |
| `METHOD_NOT_ALLOWED` | `failed-precondition` |
| `UNAVAILABLE` (service unreachable) | `unavailable` |
| anything else | `internal` |

## Security notes

- The api key is read with `defineSecret('ABONEH_LIVE_KEY')` and injected only into this function.
  It is never in the code, the repository or the app.
- The callable requires a signed-in Firebase user (`request.auth`). Anonymous callers are refused.
- Put your own rules in `authorize()`: a parent may only request a trip their student is in, and a
  driver token may only be issued to that trip's driver. Without those checks any signed-in user
  could open a camera room.
- Only the six functions above are reachable through the wrapper; the function refuses any other
  name.
- `endSession` closes a live broadcast for every viewer: allow it only for that trip's driver or an
  admin in `authorize()`.
