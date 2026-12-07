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
  `listWatchRequests`, `createDriverToken`, `getServiceInfo`.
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

Optional: set `ABONEH_LIVE_URL` if the service address ever changes. The default is
`https://187.124.115.49:9966`.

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
- Only the four functions above are reachable through the wrapper; the function refuses any other
  name.
