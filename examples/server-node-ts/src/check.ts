/**
 * Smoke test: node --experimental-strip-types src/check.ts
 * Needs ABONEH_LIVE_URL and ABONEH_LIVE_KEY in the environment.
 */
import { createLive, serviceInfo, requestWatch, driverToken, watchRequests } from './live.js';

const url = process.env.ABONEH_LIVE_URL;
const apiKey = process.env.ABONEH_LIVE_KEY;
if (!url || !apiKey) {
  console.error('set ABONEH_LIVE_URL and ABONEH_LIVE_KEY first');
  process.exit(1);
}

const live = createLive({ url, apiKey });

const info = await serviceInfo(live);
console.log('service:', info.service, info.version, 'media:', info.url);

const trip = 'demo-' + Math.random().toString(36).slice(2, 8);
const watch = await requestWatch(live, trip, 'driver-1', 'parent-1', 'student-1');
console.log('watch request:', watch.requestId, 'room:', watch.room, 'token length:', watch.viewerToken.length);

const list = await watchRequests(live, trip, 'driver-1');
console.log('open requests for driver-1:', list.requests.length);

const driver = await driverToken(live, trip, 'driver-1', 'Ahmed');
console.log('driver token room:', driver.room, 'role:', driver.role);

// Errors are typed, not thrown as plain strings:
try {
  await requestWatch(live, trip, 'driver-1', '');
} catch (e) {
  console.log('expected error:', (e as Error).message);
}
