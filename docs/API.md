# Aboneh Live API — v1

Live camera from a driver's phone to parents, inside the Aboneh app. The video itself is WebRTC;
this API only hands out short-lived tokens and keeps the session log. You call it from **your
server**, never from the mobile app.

- **Service URL:** given to you by the service owner, e.g. `https://live.example.com`
- **Auth:** header `x-api-key: <secret>` (or `Authorization: Bearer <secret>`) on every call
- **Transport:** HTTPS, JSON in, JSON out
- **Version:** v1 (service 0.2.0)

---

## 1. Callable functions (recommended)

One endpoint, one function name plus its data, one JSON answer — the same shape as a callable
function: you call `createWatchRequest(data)` and get a result object back, no per-resource routes.

```
POST {url}/call
content-type: application/json
x-api-key: <secret>

{ "name": "createWatchRequest", "data": { "tripId": "55", "driverId": "d-9", "viewerId": "p-3" } }
```

Success — HTTP 200:

```json
{ "result": { "requestId": "0b0c…", "room": "trip-55", "viewerToken": "eyJ…", "expiresIn": 600,
              "url": "wss://live.example.com", "driverNotified": "pending-driver-poll" } }
```

Failure — HTTP 400 / 401 / 404, body:

```json
{ "error": { "status": "INVALID_ARGUMENT", "message": "missing: viewerId" } }
```

| status | HTTP | meaning |
|---|---|---|
| `UNAUTHENTICATED` | 401 | missing or wrong api key |
| `INVALID_ARGUMENT` | 400 | a required field is missing |
| `NOT_FOUND` | 404 | no such function name |
| `METHOD_NOT_ALLOWED` | 405 | anything other than POST |
| `INTERNAL` | 500 | unexpected server error |

Field names are accepted in camelCase (`tripId`) or snake_case (`trip_id`); answers are always
camelCase.

### `createWatchRequest`

A parent asks to watch a trip. Call it after **your** server has checked that this parent may watch
this trip.

| data | required | notes |
|---|---|---|
| `tripId` | yes | your trip id. One room per trip |
| `driverId` | yes | your driver id |
| `viewerId` | yes | your parent/user id |
| `studentId` | no | kept in the session log and inside the viewer token |

Result: `requestId`, `room`, `viewerToken` (view-only, 10 minutes), `expiresIn`, `url`,
`driverNotified`. Hand `url` and `viewerToken` to the parent's app.

### `listWatchRequests`

Open requests from the last 2 minutes, for the driver app to poll through your server.

| data | required | notes |
|---|---|---|
| `tripId` | yes | |
| `driverId` | no | only this driver's requests |

Result: `{ "requests": [ { "id", "tripId", "driverId", "viewerId", "studentId", "at" } ] }`

### `createDriverToken`

Driver token that may publish the camera. Valid 1 hour.

| data | required | notes |
|---|---|---|
| `tripId` | yes | |
| `driverId` | yes | |
| `name` | no | shown to viewers |

Result: `{ "token", "room", "role": "driver", "url", "expiresIn": 3600 }`

### `getServiceInfo`

No data. Result: `{ "service": "aboneh-live", "version", "apiVersion", "url", "now" }` — use it as
the first call after configuration to confirm the address and the key.

### TypeScript client

`examples/server-node-ts/` in this repository has a typed client (one file, no dependencies) and
the four functions above ready to import:

```ts
import { createLive, requestWatch, driverToken } from './live.js';

const live = createLive({ url: process.env.ABONEH_LIVE_URL!, apiKey: process.env.ABONEH_LIVE_KEY! });

// parent tapped "Watch live", after your own permission check
const watch = await requestWatch(live, tripId, driverId, parentId, studentId);
// -> watch.viewerToken + watch.url go to the parent's app

// driver accepted the request
const driver = await driverToken(live, tripId, driverId, driverName);
// -> driver.token + driver.url go to the driver's app
```

---

## 2. REST (also available)

Same four operations as plain REST routes, if you prefer them. Bodies and answers use snake_case.

| method | path | same as |
|---|---|---|
| POST | `/v1/watch-requests` | `createWatchRequest` |
| GET | `/v1/watch-requests?trip_id=&driver_id=` | `listWatchRequests` |
| POST | `/v1/token` | `createDriverToken` |
| GET | `/v1/health` | liveness, no key needed |

`POST /v1/watch-requests`

```json
{ "trip_id": "55", "driver_id": "d-9", "viewer_id": "p-3", "student_id": "s-1" }
```

200:

```json
{ "request_id": "0b0c…", "room": "trip-55", "viewer_token": "eyJ…", "expires_in": 600,
  "url": "wss://live.example.com", "driver_notified": "pending-driver-poll" }
```

`POST /v1/token`

```json
{ "trip_id": "55", "driver_id": "d-9", "name": "Ahmed" }
```

200: `{ "token": "eyJ…", "room": "trip-55", "role": "driver", "url": "wss://live.example.com" }`

Errors are `{"error": "…"}` with 400 (missing field) or 401 (bad key).

---

## Security notes

- A room can only be joined with a token signed by this API. Tokens are short-lived and bound to
  one room.
- Viewer tokens: 10 minutes, `canPublish=false`, `canSubscribe=true`.
- Driver tokens: 1 hour, can publish.
- The api key stays on your server. The app only ever receives a token and a URL.
- Every call is written to the session log (who asked, for which driver, trip and student).
