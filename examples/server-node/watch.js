// Your backend (Node 18+). The secret key stays here, never in the mobile app.
// Two ways to call the service: callable functions (see ../server-node-ts) or plain REST (here).
const LIVE = process.env.ABONEH_LIVE_URL;      // e.g. https://host:port
const KEY = process.env.ABONEH_LIVE_KEY;       // secret, from the service owner

async function call(path, body) {
  const r = await fetch(LIVE + path, {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'x-api-key': KEY },
    body: JSON.stringify(body),
  });
  if (!r.ok) throw new Error(path + ' -> ' + r.status + ' ' + (await r.text()));
  return r.json();
}

// 1) Parent taps "Watch live": check they may watch this trip first (your rules), then:
export const requestWatch = (trip, driver, parent, student) =>
  call('/v1/watch-requests', { trip_id: trip, driver_id: driver, viewer_id: parent, student_id: student });
//   -> { viewer_token, url, request_id }  send viewer_token + url to the parent's app

// 2) Driver accepted (after your FCM push): get a driver token and send it to the driver's app
export const driverToken = (trip, driver) => call('/v1/token', { trip_id: trip, driver_id: driver });
