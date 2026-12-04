# Aboneh Live API v1

Base URL: the `url` host given by the service owner (HTTPS). All bodies are JSON.
Auth: header `x-api-key: <secret>` on every `/v1/*` call. Server-to-server only. Never ship the key in the app.
Admin endpoints use `x-admin-key` instead.

## POST /v1/watch-requests
A parent asks to watch a trip. Your server calls this after checking the parent may watch.

Body:
| field | required | notes |
|---|---|---|
| trip_id | yes | your trip id. One room per trip |
| driver_id | yes | your driver id |
| viewer_id | yes | your parent/user id |
| student_id | no | stored in the audit log and in the viewer token attributes |

200:
```json
{ "request_id": "uuid", "room": "trip-55", "viewer_token": "<jwt>", "expires_in": 600,
  "url": "wss://HOST:PORT", "driver_notified": "pending-driver-poll" }
```
`viewer_token` is view-only (cannot publish). Pass `url` and `viewer_token` to the parent's app.
400 `{"error":"missing: viewer_id"}`, 401 `{"error":"invalid key"}`.

## GET /v1/watch-requests?trip_id=&driver_id=
Open requests from the last 2 minutes (for the driver app to poll through your server). `driver_id` optional filter.
200: `{ "requests": [ {id, trip_id, driver_id, viewer_id, student_id, at} ] }`

## POST /v1/token
Driver token (can publish video).
Body: `trip_id` (yes), `driver_id` (yes), `name` (no). 200: `{ token, room, role: "driver", url }`. Valid 1 hour.

## Admin (x-admin-key)
- `GET /v1/admin/rooms`: live rooms from the media server.
- `GET /v1/admin/audit`: last 500 events (token issued, watch request with driver/viewer/student).

## Security notes
- A room can only be joined with a token signed by this API. Tokens are short-lived and bound to one room.
- Viewer tokens: 10 minutes, `canPublish=false`. Driver tokens: 1 hour.
- Demo endpoints (`/demo/*`) work only for trip ids starting with `demo-` and need the demo access code.
