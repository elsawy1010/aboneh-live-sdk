/**
 * Typed client for the Aboneh Live callable API.
 *
 * One endpoint, one function name + its data, one JSON answer:
 *   POST {url}/call   { "name": "createWatchRequest", "data": { ... } }  ->  { "result": { ... } }
 *
 * Keep this file on YOUR server. The api key never goes into the mobile app.
 */

export interface WatchRequest {
  /** Audit id of this request. */
  requestId: string;
  /** Room name, e.g. "trip-55". One room per trip. */
  room: string;
  /** View-only token for the parent's app. 10 minutes. */
  viewerToken: string;
  expiresIn: number;
  /** Media server URL to hand to the SDK together with the token. */
  url: string;
  driverNotified: 'pending-driver-poll' | string;
}

export interface WatchRequestRecord {
  id: string;
  tripId: string;
  driverId: string;
  viewerId: string;
  studentId: string | null;
  at: string;
}

export interface DriverToken {
  /** Publish token for the driver's app. 1 hour. */
  token: string;
  room: string;
  role: 'driver';
  url: string;
  expiresIn: number;
}

export interface ServiceInfo {
  service: 'aboneh-live';
  version: string;
  apiVersion: string;
  url: string;
  now: string;
}

/** Every callable, with the shape of its data and of its result. */
export interface Callables {
  createWatchRequest: {
    data: { tripId: string; driverId: string; viewerId: string; studentId?: string };
    result: WatchRequest;
  };
  listWatchRequests: {
    data: { tripId: string; driverId?: string };
    result: { requests: WatchRequestRecord[] };
  };
  createDriverToken: {
    data: { tripId: string; driverId: string; name?: string };
    result: DriverToken;
  };
  getServiceInfo: {
    data: Record<string, never>;
    result: ServiceInfo;
  };
}

export type CallableName = keyof Callables;

/** Thrown for any non-2xx answer. `status` is the server's code, e.g. INVALID_ARGUMENT. */
export class LiveCallError extends Error {
  readonly status: string;
  readonly httpStatus: number;
  constructor(message: string, status: string, httpStatus: number) {
    super(message);
    this.name = 'LiveCallError';
    this.status = status;
    this.httpStatus = httpStatus;
  }
}

export interface LiveClientOptions {
  /** Service address, e.g. https://live.example.com */
  url: string;
  /** Secret api key from the service owner. Server side only. */
  apiKey: string;
  /** Optional timeout in ms (default 15000). */
  timeoutMs?: number;
  /** For tests: swap the fetch implementation. */
  fetch?: typeof fetch;
}

export interface LiveClient {
  call<K extends CallableName>(name: K, data: Callables[K]['data']): Promise<Callables[K]['result']>;
}

export function liveClient(options: LiveClientOptions): LiveClient {
  const base = options.url.replace(/\/+$/, '');
  const doFetch = options.fetch ?? globalThis.fetch;
  if (!doFetch) throw new Error('No fetch available: use Node 18+ or pass options.fetch');

  async function call<K extends CallableName>(name: K, data: Callables[K]['data']): Promise<Callables[K]['result']> {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), options.timeoutMs ?? 15000);
    let res: Response;
    try {
      res = await doFetch(base + '/call', {
        method: 'POST',
        headers: { 'content-type': 'application/json', 'x-api-key': options.apiKey },
        body: JSON.stringify({ name, data }),
        signal: controller.signal,
      });
    } catch (err) {
      throw new LiveCallError('cannot reach the live service: ' + (err as Error).message, 'UNAVAILABLE', 0);
    } finally {
      clearTimeout(timer);
    }

    let body: unknown = null;
    try {
      body = await res.json();
    } catch {
      /* non-JSON answer */
    }

    const error = (body as { error?: { status?: string; message?: string } } | null)?.error;
    if (error) throw new LiveCallError(error.message ?? 'call failed', error.status ?? 'UNKNOWN', res.status);
    if (!res.ok) throw new LiveCallError('HTTP ' + res.status, 'UNKNOWN', res.status);

    return (body as { result: Callables[K]['result'] }).result;
  }

  return { call };
}
