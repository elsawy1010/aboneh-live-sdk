/**
 * The four functions your backend needs, typed and ready to use.
 * Create the client once at startup and pass it around.
 */
import { liveClient, type LiveClient, type LiveClientOptions } from './callable.js';

export * from './callable.js';

export function createLive(options: LiveClientOptions): LiveClient {
  return liveClient(options);
}

/** Parent tapped "Watch live": returns a view-only token + url for the parent's app. */
export const requestWatch = (
  live: LiveClient,
  tripId: string,
  driverId: string,
  viewerId: string,
  studentId?: string,
) => live.call('createWatchRequest', { tripId, driverId, viewerId, studentId });

/** Driver accepted: publish token + url for the driver's app. */
export const driverToken = (live: LiveClient, tripId: string, driverId: string, name?: string) =>
  live.call('createDriverToken', { tripId, driverId, name });

/** Open watch requests in the last 2 minutes, for the driver app to poll through your server. */
export const watchRequests = (live: LiveClient, tripId: string, driverId?: string) =>
  live.call('listWatchRequests', { tripId, driverId });

/** Health of the service and the media URL to use. */
export const serviceInfo = (live: LiveClient) => live.call('getServiceInfo', {});
