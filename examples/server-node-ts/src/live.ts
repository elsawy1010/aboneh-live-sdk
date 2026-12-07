/**
 * The four functions your backend needs, typed and ready to use.
 * Create the client once at startup and pass it around.
 */
import { liveClient, type LiveClient, type LiveClientOptions } from './callable.js';

export * from './callable.js';

export function createLive(options: LiveClientOptions): LiveClient {
  return liveClient(options);
}

/** How long this parent's session may run: 0.5 to 240 minutes (0.5 = 30 seconds). Default 60. */
export interface SessionOptions {
  maxMinutes?: number;
}

/** Parent tapped "Watch live": returns a view-only token + url + the session for the parent's app. */
export const requestWatch = (
  live: LiveClient,
  tripId: string,
  driverId: string,
  viewerId: string,
  studentId?: string,
  options: SessionOptions = {},
) => live.call('createWatchRequest', { tripId, driverId, viewerId, studentId, maxMinutes: options.maxMinutes });

/** Driver accepted: publish token + url + the driver session for the driver's app. No time cap. */
export const driverToken = (live: LiveClient, tripId: string, driverId: string, name?: string) =>
  live.call('createDriverToken', { tripId, driverId, name });

/**
 * Closes a session now.
 *   endSession(live, tripId, { viewerId })  -> only that parent's session ends
 *   endSession(live, tripId, { reason })    -> the driver session ends for everyone (room deleted)
 */
export const endSession = (
  live: LiveClient,
  tripId: string,
  options: { viewerId?: string; reason?: string } = {},
) => live.call('endSession', { tripId, viewerId: options.viewerId, reason: options.reason });

/**
 * Current state without creating anything. Pass the parent's id for their own session, or leave it
 * out for the driver session. Use it when an app comes back to the foreground.
 */
export const sessionInfo = (live: LiveClient, tripId: string, viewerId?: string) =>
  live.call('sessionInfo', { tripId, viewerId });

/** Open watch requests in the last 2 minutes, for the driver app to poll through your server. */
export const watchRequests = (live: LiveClient, tripId: string, driverId?: string) =>
  live.call('listWatchRequests', { tripId, driverId });

/** Health of the service and the media URL to use. */
export const serviceInfo = (live: LiveClient) => live.call('getServiceInfo', {});
