/**
 * Smoke test: node --experimental-strip-types src/check.ts
 * Needs ABONEH_LIVE_URL and ABONEH_LIVE_KEY in the environment.
 */
import {
  createLive,
  serviceInfo,
  requestWatch,
  driverToken,
  watchRequests,
  sessionInfo,
  endSession,
} from './live.js';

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

// 1) parent asks for 30 seconds
const watch = await requestWatch(live, trip, 'driver-1', 'parent-1', 'student-1', { maxMinutes: 0.5 });
console.log('viewer session:', watch.sessionId, watch.state, '| room:', watch.room,
  '| max:', watch.maxMinutes, 'min | left:', watch.remainingSeconds + 's', '| driver:', watch.driverState);

// 2) the same parent asks again: same session, same deadline, no reset
const again = await requestWatch(live, trip, 'driver-1', 'parent-1');
console.log('same parent again -> same session:', again.sessionId === watch.sessionId,
  '| left:', again.remainingSeconds + 's');

// 3) a second parent gets their own session in the same room
const other = await requestWatch(live, trip, 'driver-1', 'parent-2', undefined, { maxMinutes: 20 });
console.log('second parent:', other.sessionId !== watch.sessionId ? 'own session' : 'SAME (unexpected)',
  '| same room:', other.room === watch.room, '| left:', other.remainingSeconds + 's');

const list = await watchRequests(live, trip, 'driver-1');
console.log('open requests for driver-1:', list.requests.length);

// 4) driver session: no deadline, knows how many parents hold a session
const driver = await driverToken(live, trip, 'driver-1', 'Ahmed');
console.log('driver session:', driver.sessionId, driver.state, '| room:', driver.room,
  '| viewer sessions:', driver.viewerSessions, '| idle close:', driver.idleCloseSeconds + 's');

const driverInfo = await sessionInfo(live, trip);
console.log('sessionInfo (driver):', driverInfo.kind, driverInfo.state,
  'viewerSessions' in driverInfo ? '| viewer sessions: ' + driverInfo.viewerSessions : '');

const mine = await sessionInfo(live, trip, 'parent-1');
console.log('sessionInfo (parent-1):', mine.kind, mine.state,
  'remainingSeconds' in mine ? '| left: ' + mine.remainingSeconds + 's' : '');

// 5) one parent leaves: only their session ends
const left = await endSession(live, trip, { viewerId: 'parent-1', reason: 'parent-left' });
console.log('parent-1 ended:', left.ended, left.kind, left.reason);
const afterLeave = await sessionInfo(live, trip);
console.log('driver session after that parent left:', afterLeave.state,
  'viewerSessions' in afterLeave ? '| viewer sessions: ' + afterLeave.viewerSessions : '');

// 6) driver finishes: the room goes for everyone
const closed = await endSession(live, trip, { reason: 'driver-finished' });
console.log('driver session ended:', closed.ended, closed.kind, '| room deleted:', closed.roomDeleted);

const parent2 = await sessionInfo(live, trip, 'parent-2');
console.log('parent-2 after driver closed:', parent2.state,
  'endedReason' in parent2 ? parent2.endedReason : '');

// 7) a new request after the close lands in a new room
const fresh = await requestWatch(live, trip, 'driver-1', 'parent-1', undefined, { maxMinutes: 0.5 });
console.log('new session after close:', fresh.sessionId !== watch.sessionId ? 'new room, old tokens dead' : 'SAME (unexpected)');

// 8) typed errors
try {
  await requestWatch(live, trip, 'driver-1', '');
} catch (e) {
  console.log('expected error:', (e as Error).message);
}
