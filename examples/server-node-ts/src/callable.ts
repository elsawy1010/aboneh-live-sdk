/**
 * Typed client for the Aboneh Live callable API.
 *
 * One endpoint, one function name + its data, one JSON answer:
 *   POST {url}/call   { "name": "createWatchRequest", "data": { ... } }  ->  { "result": { ... } }
 *
 * Keep this file on YOUR server. The api key never goes into the mobile app.
 */

/**
 * A parent's own session. It starts the moment its token is issued (loading counts) and ends at its
 * deadline, when the parent ends it, or when the driver session it watches closes.
 */
export interface ViewerSessionView {
  kind: 'viewer';
  sessionId: string;
  /** Room to join: trip-<tripId>-d<driverSessionId>. */
  room: string;
  tripId: string;
  viewerId: string;
  driverSessionId: string;
  /** Is the room up yet: pending | live | ended | none. */
  driverState: 'pending' | 'live' | 'ended' | 'none';
  /** The length this parent asked for, in minutes (0.5 = 30 seconds). */
  maxMinutes: number;
  /** live from issuance, ended afterwards. */
  state: 'live' | 'ended';
  /** When the token was issued. */
  startedAt: string;
  startedAtMillis: number;
  /** The deadline: exact from the start. */
  expiresAt: string;
  expiresAtMillis: number;
  remainingSeconds: number;
  endedAt: string | null;
  /** expired | ended-by-request | driver-session-closed */
  endedReason: string | null;
  participants: number;
  viewersInRoom: number;
}

/**
 * The trip's driver session: the room the camera publishes into. No time cap; it stays up while
 * parents are watching and closes about 90 seconds after the last of them goes away.
 */
export interface DriverSessionView {
  kind: 'driver';
  sessionId: string;
  room: string;
  tripId: string;
  /** pending until someone is in the room, live after that, ended once the room is gone. */
  state: 'pending' | 'live' | 'ended' | 'none';
  createdAt: string;
  participants: number;
  viewersInRoom: number;
  /** Parents holding a live viewer session. */
  viewerSessions: number;
  idleCloseSeconds: number;
  idleSince: string | null;
  endedAt: string | null;
  /** idle | ended-by-request */
  endedReason: string | null;
}

export interface EndSessionResult {
  ended: boolean;
  kind: 'viewer' | 'driver';
  room: string | null;
  sessionId: string | null;
  viewerId?: string;
  reason: string;
  endedAt: string | null;
  roomDeleted?: boolean;
}

export interface WatchRequest extends ViewerSessionView {
  /** Audit id of this request. */
  requestId: string;
  /** View-only token for the parent's app. Never outlives the session. */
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

export interface DriverToken extends DriverSessionView {
  /** Publish token for the driver's app. 1 hour, but the session deadline closes the room earlier. */
  token: string;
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
    data: { tripId: string; driverId: string; viewerId: string; studentId?: string; maxMinutes?: number };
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
  /**
   * Close a session now. With viewerId: only that parent's session. Without it: the driver
   * session, which deletes the room and disconnects every parent.
   */
  endSession: {
    data: { tripId: string; viewerId?: string; reason?: string };
    result: EndSessionResult;
  };
  /** Current state without creating anything. With viewerId: that parent; without: the driver session. */
  sessionInfo: {
    data: { tripId: string; viewerId?: string };
    result: ViewerSessionView | DriverSessionView;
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
