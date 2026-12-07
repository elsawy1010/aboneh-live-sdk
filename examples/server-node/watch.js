// Your backend (Node 18+). The secret key stays here, never in the mobile app.
// Plain REST, no dependencies. Same operations as the callable API (see ../server-node-ts).
const LIVE = process.env.ABONEH_LIVE_URL;      // e.g. https://host:port
const KEY = process.env.ABONEH_LIVE_KEY;       // secret, from the service owner

async function call(path, body = {}, method = 'POST') {
  const url = LIVE + path + (method === 'GET' ? '?' + new URLSearchParams(body).toString() : '');
  const r = await fetch(url, {
    method,
    headers: { 'content-type': 'application/json', 'x-api-key': KEY },
    ...(method === 'GET' ? {} : { body: JSON.stringify(body) }),
  });
  if (!r.ok) throw new Error(path + ' -> ' + r.status + ' ' + (await r.text()));
  return r.json();
}

// 1) A parent taps "Watch live" (check that this parent may watch this trip first, your rules).
//    maxMinutes = how long THIS parent may watch: 0.5-240, 0.5 = 30 seconds, default 60.
//    Their countdown starts now, at token issuance, loading included.
export const requestWatch = (trip, driver, parent, student, maxMinutes) =>
  call('/v1/watch-requests', {
    trip_id: trip, driver_id: driver, viewer_id: parent, student_id: student, max_minutes: maxMinutes,
  });
//   -> { viewer_token, url, session_id, expires_at, remaining_seconds, ... }
//   send viewer_token + url + the session fields to the parent's app

// 2) The driver accepted (after your FCM push). The driver session has no time cap: it lives while
//    parents are watching and closes about 90s after the last of them goes away.
export const driverToken = (trip, driver, name) =>
  call('/v1/token', { trip_id: trip, driver_id: driver, name });
//   -> { token, url, session_id, state, viewer_sessions, viewers_in_room, ... }

// 3) Is a session still running? Without viewerId: the driver session. With it: that parent's own.
//    Use it when an app comes back to the foreground, before starting or joining anything new.
export const sessionInfo = (trip, viewerId) =>
  call('/v1/sessions/info', { trip_id: trip, ...(viewerId ? { viewer_id: viewerId } : {}) }, 'GET');
//   -> { kind, state, session_id, remaining_seconds, driver_state, ... }

// 4) A parent left or closed the screen: only their session ends, everyone else keeps watching.
export const endViewerSession = (trip, viewerId, reason = 'parent-left') =>
  call('/v1/sessions/end', { trip_id: trip, viewer_id: viewerId, reason });

// 5) The driver finished the trip: the room is deleted and every parent is disconnected.
export const endDriverSession = (trip, reason = 'driver-finished') =>
  call('/v1/sessions/end', { trip_id: trip, reason });
//   -> { ended, kind: 'driver', room, session_id, reason, ended_at }
