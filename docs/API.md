# Aboneh Live API — v1

Live camera from a driver's phone to parents, inside the Aboneh app. The video itself is WebRTC;
this API only hands out short-lived tokens, keeps the session log and closes sessions when their
time is up. You call it from **your server**, never from the mobile app.

- **Service URL:** given to you by the service owner, e.g. `https://live.example.com`
- **Auth:** header `x-api-key: <secret>` (or `Authorization: Bearer <secret>`) on every call
- **Transport:** HTTPS, JSON in, JSON out
- **Version:** v1 (service 0.3.0; that is the backend service version, not the Android SDK, which is at 0.3.1)

---

## 0. The two sessions

There are two different sessions, and they are not the same thing as "someone is connected".

| | **viewer session** (parent ↔ server) | **driver session** (driver ↔ server) |
|---|---|---|
| how many | one per parent per trip | one per trip |
| starts | the moment its token is issued (loading counts) | the moment its token is issued |
| length | the `maxMinutes` you send, then it ends | no time cap |
| ends when | the deadline passes, the parent ends it, or the driver session closes | there has been no viewer inside the room and no live viewer session for `VIEWER_IDLE_CLOSE_SECONDS` (default 90s), or your server ends it |
| what the parent sees | their own countdown | whether the room is up (`driverState`) |
| what the driver sees | how many parents hold a session (`viewerSessions`) and how many are in the room (`viewersInRoom`) | — |

What the server enforces, so your app does not have to:

- **The parent's clock starts at token issuance.** From the second `createWatchRequest` answers, the
  minutes you asked for are being spent, loading included. Asking again for the same parent while
  their session is still running returns **the same session and the same deadline** (no reset).
- **A viewer session is per parent.** Two parents watching the same trip have two sessions, two
  countdowns and two tokens; both are in the same room.
- **The driver session lives on presence.** It stays up while a viewer is in the room or a parent
  still holds a live viewer session, and closes on its own about 90 seconds after the last of them
  goes away. `VIEWER_IDLE_CLOSE_SECONDS` on the server changes that window.
- **A closed session cannot be reopened.** Every driver session gets its own room name
  (`trip-<tripId>-d<driverSessionId>`), so a token from an older session points at a room that no
  longer exists. The server also deletes a closed room if a stale token manages to recreate it.
- **The driver cannot kick a parent and cannot end a parent's session.** Closing is either the
  server's timer or an explicit `endSession` call from your backend.
- **A token never outlives its session.** The viewer token expires at the session deadline, so the
  media server drops that connection when the time is up.

---

## 1. Callable functions (recommended)

One endpoint, one function name plus its data, one JSON answer — the same shape as a callable
function: you call `createWatchRequest(data)` and get a result object back, no per-resource routes.

```
POST {url}/call
content-type: application/json
x-api-key: <secret>

{ "name": "createWatchRequest", "data": { "tripId": "55", "driverId": "d-9", "viewerId": "p-3", "maxMinutes": 20 } }
```

Success — HTTP 200:

```json
{ "result": { "requestId": "0b0c…", "viewerToken": "eyJ…", "expiresIn": 1205,
              "url": "wss://live.example.com", "driverNotified": "pending-driver-poll",
              "kind": "viewer", "sessionId": "eeb6056b", "room": "trip-55-dc3badc8b",
              "tripId": "55", "viewerId": "p-3", "driverSessionId": "c3badc8b",
              "driverState": "pending", "maxMinutes": 20, "state": "live",
              "startedAt": "2026-12-07T02:57:58.247Z", "startedAtMillis": 1796612278247,
              "expiresAt": "2026-12-07T03:17:58.247Z", "expiresAtMillis": 1796613478247,
              "expiresAtExact": true, "remainingSeconds": 1200,
              "endedAt": null, "endedReason": null, "participants": 0, "viewersInRoom": 0 } }
```

Failure — HTTP 400 / 401 / 404, body:

```json
{ "error": { "status": "INVALID_ARGUMENT", "message": "missing: viewerId" } }
```

| status | HTTP | meaning |
|---|---|---|
| `UNAUTHENTICATED` | 401 | missing or wrong api key |
| `INVALID_ARGUMENT` | 400 | a required field is missing or out of range |
| `NOT_FOUND` | 404 | no such function name |
| `METHOD_NOT_ALLOWED` | 405 | anything other than POST |
| `INTERNAL` | 500 | unexpected server error |

Field names are accepted in camelCase (`tripId`) or snake_case (`trip_id`); answers are always
camelCase.

### Viewer session fields (`createWatchRequest`, `sessionInfo` with a `viewerId`)

| field | type | notes |
|---|---|---|
| `kind` | `"viewer"` | tells the two session kinds apart |
| `sessionId` | string | id of this parent's session |
| `room` | string | room to join: `trip-<tripId>-d<driverSessionId>` |
| `viewerId` | string | the parent this session belongs to |
| `driverSessionId` | string | the driver session this parent is watching |
| `driverState` | `pending` \| `live` \| `ended` \| `none` | is the room up yet |
| `maxMinutes` | number | the length you asked for |
| `state` | `live` \| `ended` | a viewer session is live from issuance |
| `startedAt` / `startedAtMillis` | ISO / epoch ms | when the token was issued |
| `expiresAt` / `expiresAtMillis` | ISO / epoch ms | the deadline (exact from the start) |
| `remainingSeconds` | number | seconds left, as the server counts them |
| `endedReason` | string \| null | `expired`, `ended-by-request`, `driver-session-closed` |
| `participants` / `viewersInRoom` | number | people in the room / parents inside it right now |

### Driver session fields (`createDriverToken`, `sessionInfo` without a `viewerId`)

| field | type | notes |
|---|---|---|
| `kind` | `"driver"` | |
| `sessionId` | string | id of the driver session |
| `room` | string | room the camera publishes into |
| `state` | `pending` \| `live` \| `ended` | `pending` until someone is in the room |
| `participants` / `viewersInRoom` | number | people in the room / parents inside it |
| `viewerSessions` | number | parents holding a live viewer session |
| `idleCloseSeconds` | number | how long the room survives with no viewers |
| `idleSince` | ISO \| null | since when it has had no viewers |
| `endedReason` | string \| null | `idle`, `ended-by-request` |

### `createWatchRequest`

A parent asks to watch a trip. Call it after **your** server has checked that this parent may watch
this trip.

| data | required | notes |
|---|---|---|
| `tripId` | yes | your trip id |
| `driverId` | yes | your driver id |
| `viewerId` | yes | your parent/user id |
| `studentId` | no | kept in the session log and inside the viewer token |
| `maxMinutes` | no | this parent's session length, `0.5`–`240` minutes, default `60`. Decimals allowed (`0.5` = 30 seconds) |

Result: `requestId`, `viewerToken` (view-only, dies with the session), `expiresIn`, `url`,
`driverNotified`, plus the viewer session fields. Hand `url`, `viewerToken` and the session fields to
the parent's app.

If this parent already has a live session for the trip, the answer is that same session: same
`sessionId`, same deadline, no reset. If the driver session is gone, a new one is created and the
parent gets a new session in the new room.

### `listWatchRequests`

Open requests from the last 2 minutes, for the driver app to poll through your server.

| data | required | notes |
|---|---|---|
| `tripId` | yes | |
| `driverId` | no | only this driver's requests |

Result: `{ "requests": [ { "id", "tripId", "driverId", "viewerId", "studentId", "at" } ] }`

### `createDriverToken`

Driver token that may publish the camera. Valid 1 hour. The driver session has no time cap: it lives
while parents are watching and closes after the idle window.

| data | required | notes |
|---|---|---|
| `tripId` | yes | |
| `driverId` | yes | |
| `name` | no | shown to viewers |

Result: `{ "token", "role": "driver", "expiresIn": 3600, "url" }` plus the driver session fields.

### `sessionInfo`

Reads the current state without creating or changing anything. Use it when an app comes back to the
foreground, before starting or joining anything new.

| data | required | notes |
|---|---|---|
| `tripId` | yes | |
| `viewerId` | no | with it: that parent's session; without it: the driver session |

Result: the matching session fields. If there is none: `{ "kind": "viewer"|"driver", "state": "none",
"tripId": "55" }`.

### `endSession`

Closes a session now.

| data | required | notes |
|---|---|---|
| `tripId` | yes | |
| `viewerId` | no | with it: only that parent's session ends (their stream stops, everyone else keeps watching). Without it: the driver session ends, the room is deleted and every parent is disconnected |
| `reason` | no | short text kept in the session log, e.g. `parent-left`, `driver-finished` |

Result (viewer): `{ "ended": true, "kind": "viewer", "sessionId", "room", "viewerId", "reason", "endedAt" }`.
Result (driver): `{ "ended": true, "kind": "driver", "sessionId", "room", "reason", "endedAt", "roomDeleted": true }`.
Already ended: `{ "ended": false, "reason": "already ended" }`.

The driver app itself never gets the api key: it asks your backend, and your backend makes this call.

### `getServiceInfo`

No data. Result: `{ "service": "aboneh-live", "version", "apiVersion", "url", "now" }` — use it as
the first call after configuration to confirm the address and the key.

### TypeScript client

`examples/server-node-ts/` in this repository has a typed client (one file, no dependencies) and the
functions above ready to import:

```ts
import { createLive, requestWatch, driverToken, endSession, sessionInfo } from './live.js';

const live = createLive({ url: process.env.ABONEH_LIVE_URL!, apiKey: process.env.ABONEH_LIVE_KEY! });

// parent tapped "Watch live", after your own permission check: 20 minutes for this parent
const watch = await requestWatch(live, tripId, driverId, parentId, studentId, { maxMinutes: 20 });
// -> watch.viewerToken, watch.url and the session fields go to the parent's app

// driver accepted the request
const driver = await driverToken(live, tripId, driverId, driverName);
// -> driver.token, driver.url and the session fields go to the driver's app

// that parent left
await endSession(live, tripId, { viewerId: parentId, reason: 'parent-left' });

// driver finished the trip: closes the room for everyone
await endSession(live, tripId, { reason: 'driver-finished' });

// app back in the foreground: is the session still running?
const info = await sessionInfo(live, tripId, parentId);
```

---

## 2. REST (also available)

Same operations as plain REST routes, if you prefer them. Bodies and answers use snake_case.

| method | path | same as |
|---|---|---|
| POST | `/v1/watch-requests` | `createWatchRequest` |
| GET | `/v1/watch-requests?trip_id=&driver_id=` | `listWatchRequests` |
| POST | `/v1/token` | `createDriverToken` |
| POST | `/v1/sessions/end` | `endSession` |
| GET | `/v1/sessions/info?trip_id=&viewer_id=` | `sessionInfo` |
| GET | `/v1/health` | liveness, no key needed |

`POST /v1/watch-requests`

```json
{ "trip_id": "55", "driver_id": "d-9", "viewer_id": "p-3", "student_id": "s-1", "max_minutes": 20 }
```

200:

```json
{ "request_id": "0b0c…", "viewer_token": "eyJ…", "expires_in": 1205,
  "url": "wss://live.example.com", "driver_notified": "pending-driver-poll",
  "kind": "viewer", "session_id": "eeb6056b", "viewer_id": "p-3", "driver_state": "pending",
  "max_minutes": 20, "state": "live", "started_at": "2026-12-07T02:57:58.247Z",
  "expires_at": "2026-12-07T03:17:58.247Z", "remaining_seconds": 1200 }
```

`POST /v1/token`

```json
{ "trip_id": "55", "driver_id": "d-9", "name": "Ahmed" }
```

200: `{ "token": "eyJ…", "room": "trip-55-dc3badc8b", "role": "driver", "url": "wss://live.example.com",
"expires_in": 3600, "kind": "driver", "session_id": "c3badc8b", "state": "pending", "participants": 0,
"viewers_in_room": 0, "viewer_sessions": 1, "idle_close_seconds": 90 }`

`POST /v1/sessions/end`

```json
{ "trip_id": "55", "viewer_id": "p-3", "reason": "parent-left" }
```

200: `{ "ended": true, "kind": "viewer", "room": "trip-55-dc3badc8b", "session_id": "eeb6056b",
"viewer_id": "p-3", "reason": "parent-left", "ended_at": "2026-12-07T02:59:10.000Z" }`

`GET /v1/sessions/info?trip_id=55&viewer_id=p-3`

200: `{ "kind": "viewer", "state": "live", "room": "trip-55-dc3badc8b", "session_id": "eeb6056b",
"viewer_id": "p-3", "driver_state": "live", "max_minutes": 20, "started_at": "…", "expires_at": "…",
"remaining_seconds": 640, "participants": 2, "viewers_in_room": 1, "ended_at": null,
"ended_reason": null }`

Errors are `{"error": "…"}` with 400 (missing field) or 401 (bad key).

---

## Security notes

- A room can only be joined with a token signed by this API. Tokens are bound to one room and one
  session, and each driver session gets a new room name, so tokens from an ended session cannot
  reopen anything.
- Viewer tokens: `canPublish=false`, `canSubscribe=true`, and they expire with the parent's session.
- Driver tokens: 1 hour, can publish. The driver session's own lifecycle closes the room.
- The driver cannot remove a parent and cannot end a parent's session: the server timer or an
  `endSession` call from your backend does.
- The api key stays on your server. The app only ever receives a token, a URL and the session fields.
- Every call is written to the session log (who asked, for which driver, trip and student, and when
  each session started, ended, expired or went idle).
