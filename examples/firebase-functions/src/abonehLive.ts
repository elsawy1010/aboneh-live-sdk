/**
 * Aboneh Live behind a Firebase Function (v2, callable).
 *
 * The app calls `abonehLive({ name, data })`; this function calls the Aboneh Live service with the
 * api key and hands the answer back unchanged. The key lives in Secret Manager, never in code.
 *
 * Setup:
 *   firebase functions:secrets:set ABONEH_LIVE_KEY      # paste the api key when asked
 *   firebase deploy --only functions:abonehLive
 */
import {
  onCall,
  HttpsError,
  type CallableRequest,
  type FunctionsErrorCode,
} from 'firebase-functions/v2/https';
import { defineSecret } from 'firebase-functions/params';

/** Secret Manager entry holding the api key. Set it with `firebase functions:secrets:set ABONEH_LIVE_KEY`. */
export const abonehLiveKey = defineSecret('ABONEH_LIVE_KEY');

/** The Aboneh Live service address. Never committed: set ABONEH_LIVE_URL in the Functions environment. */
const SERVICE_URL = (process.env.ABONEH_LIVE_URL ?? '').replace(/\/+$/, '');

/** Only these functions can be reached through the wrapper. */
const FUNCTIONS = [
  'createWatchRequest',
  'listWatchRequests',
  'createDriverToken',
  'sessionInfo',
  'endSession',
  'getServiceInfo',
] as const;
type CallableName = (typeof FUNCTIONS)[number];

export interface AbonehLiveRequest {
  name: CallableName;
  data?: Record<string, unknown>;
}

/** Service error status -> HttpsError code. */
const ERROR_CODES: Record<string, FunctionsErrorCode> = {
  UNAUTHENTICATED: 'unauthenticated',
  INVALID_ARGUMENT: 'invalid-argument',
  NOT_FOUND: 'not-found',
  METHOD_NOT_ALLOWED: 'failed-precondition',
  UNAVAILABLE: 'unavailable',
};

interface Envelope<T> {
  result?: T;
  error?: { status?: string; message?: string };
}

/**
 * Calls one function on the Aboneh Live service and returns its result.
 * Throws an HttpsError that the app receives as a normal callable error.
 */
export async function callAbonehLive<T = unknown>(
  name: CallableName,
  data: Record<string, unknown> = {},
): Promise<T> {
  if (!SERVICE_URL) {
    throw new HttpsError('failed-precondition', 'ABONEH_LIVE_URL is not set on the server');
  }
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 15_000);

  let response: Response;
  try {
    response = await fetch(SERVICE_URL + '/call', {
      method: 'POST',
      headers: {
        'content-type': 'application/json',
        'x-api-key': abonehLiveKey.value(),
      },
      body: JSON.stringify({ name, data }),
      signal: controller.signal,
    });
  } catch (err) {
    throw new HttpsError('unavailable', 'Aboneh Live is unreachable: ' + (err as Error).message);
  } finally {
    clearTimeout(timer);
  }

  let envelope: Envelope<T> = {};
  try {
    envelope = (await response.json()) as Envelope<T>;
  } catch {
    /* not JSON: fall through to the HTTP status check */
  }

  if (envelope.error) {
    const code = ERROR_CODES[envelope.error.status ?? ''] ?? 'internal';
    throw new HttpsError(code, envelope.error.message ?? 'Aboneh Live call failed');
  }
  if (!response.ok || envelope.result === undefined) {
    throw new HttpsError('internal', 'Aboneh Live answered HTTP ' + response.status);
  }
  return envelope.result;
}

/**
 * The callable the app talks to: `httpsCallable(functions, 'abonehLive')({ name, data })`.
 *
 * Auth: the caller must be signed in with Firebase Auth. Your own permission checks belong in
 * `authorize` below: who may watch this trip, and whether this caller really is that driver.
 */
export const abonehLive = onCall(
  {
    region: 'europe-west1',
    secrets: [abonehLiveKey],
    timeoutSeconds: 30,
    memory: '256MiB',
  },
  async (request: CallableRequest<AbonehLiveRequest>) => {
    if (!request.auth) {
      throw new HttpsError('unauthenticated', 'Sign in before calling abonehLive');
    }

    const payload = request.data ?? ({} as AbonehLiveRequest);
    const name = String(payload.name ?? '');
    if (!FUNCTIONS.includes(name as CallableName)) {
      throw new HttpsError('invalid-argument', 'unknown function: ' + name);
    }
    const data = (payload.data ?? {}) as Record<string, unknown>;

    await authorize(name as CallableName, data, request);
    return callAbonehLive(name as CallableName, data);
  },
);

/**
 * Your rules. Called before every Aboneh Live call; throw HttpsError to refuse.
 * Examples:
 *   - createWatchRequest: the caller is a parent of a student in that trip (data.viewerId).
 *   - createDriverToken:  the caller is the driver of that trip (data.driverId).
 *   - endSession:         only the driver of that trip may end it early (or an admin).
 *   - sessionInfo:        the caller is in that trip (driver or a parent of it).
 */
async function authorize(
  name: CallableName,
  data: Record<string, unknown>,
  request: CallableRequest<AbonehLiveRequest>,
): Promise<void> {
  void name;
  void data;
  void request;
  // if (name === 'createDriverToken' && data.driverId !== request.auth?.uid) {
  //   throw new HttpsError('permission-denied', 'Not your trip');
  // }
}
