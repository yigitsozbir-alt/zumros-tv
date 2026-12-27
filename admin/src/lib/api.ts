import type {
  AdminDevice,
  AdminEvent,
  AdminUser,
  AuditEntry,
  Code,
  ControlMode,
  DashboardData,
  Device,
  DeviceInfo,
  FriendList,
  Kdf,
  NewSource,
  OwnedCount,
  PasswordSetup,
  Person,
  Role,
  Room,
  RoomList,
  Session,
  SharedRef,
  SharedSource,
  Source,
  SourcePatch,
  SourceTest,
  StoredConfig,
  User,
} from './types';

export const API_BASE = '/api/v1';

export type Method = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';

/** An error answer of the API (docs/api.md §1), or a failure to reach it (`code: "network"`). */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly fields: Readonly<Record<string, string>>;
  /** Seconds to wait, from `Retry-After`, on `429`. */
  readonly retryAfter: number | null;

  constructor(
    status: number,
    code: string,
    message: string,
    fields: Record<string, string> = {},
    retryAfter: number | null = null,
  ) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.fields = fields;
    this.retryAfter = retryAfter;
  }
}

export function isApiError(error: unknown, code?: string): error is ApiError {
  return error instanceof ApiError && (code === undefined || error.code === code);
}

let unauthorizedHandler: (() => void) | null = null;

/** Called when a signed-in request gets `401 unauthorized`: the session is gone. */
export function setUnauthorizedHandler(handler: (() => void) | null): void {
  unauthorizedHandler = handler;
}

export interface RequestOptions {
  body?: unknown;
  query?: Record<string, string | number | boolean | null | undefined>;
  signal?: AbortSignal;
  /** False for requests where a 401 means "not signed in yet" rather than "signed out". */
  authRedirect?: boolean;
}

export function parseRetryAfter(value: string | null, now: number = Date.now()): number | null {
  if (value === null) return null;
  const trimmed = value.trim();
  if (/^\d+$/.test(trimmed)) return Number(trimmed);
  const date = Date.parse(trimmed);
  if (Number.isNaN(date)) return null;
  return Math.max(0, Math.ceil((date - now) / 1000));
}

function buildUrl(path: string, query: RequestOptions['query']): string {
  let url = API_BASE + path;
  if (query) {
    const params = new URLSearchParams();
    for (const [key, value] of Object.entries(query)) {
      if (value !== undefined && value !== null && value !== '') params.set(key, String(value));
    }
    const text = params.toString();
    if (text) url += `?${text}`;
  }
  return url;
}

async function toApiError(response: Response): Promise<ApiError> {
  const retryAfter = response.status === 429 ? parseRetryAfter(response.headers.get('Retry-After')) : null;
  let code = fallbackCode(response.status);
  let message = response.statusText || code;
  let fields: Record<string, string> = {};
  try {
    const body = (await response.json()) as unknown;
    const error = (body as { error?: unknown } | null)?.error;
    if (error && typeof error === 'object') {
      const e = error as { code?: unknown; message?: unknown; fields?: unknown };
      if (typeof e.code === 'string') code = e.code;
      if (typeof e.message === 'string') message = e.message;
      if (e.fields && typeof e.fields === 'object') {
        fields = Object.fromEntries(
          Object.entries(e.fields as Record<string, unknown>).filter(
            (entry): entry is [string, string] => typeof entry[1] === 'string',
          ),
        );
      }
    }
  } catch {
    // Not JSON: keep the code that the status implies.
  }
  return new ApiError(response.status, code, message, fields, retryAfter);
}

function fallbackCode(status: number): string {
  switch (status) {
    case 400:
      return 'bad_request';
    case 401:
      return 'unauthorized';
    case 403:
      return 'forbidden';
    case 404:
      return 'not_found';
    case 409:
      return 'conflict';
    case 413:
      return 'payload_too_large';
    case 429:
      return 'rate_limited';
    default:
      return status >= 500 ? 'internal' : 'bad_request';
  }
}

function isAbort(error: unknown): boolean {
  return error instanceof DOMException && error.name === 'AbortError';
}

export async function apiRequest<T>(method: Method, path: string, options: RequestOptions = {}): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  if (method !== 'GET') headers['X-Zumros-Csrf'] = '1';

  let response: Response;
  try {
    response = await fetch(buildUrl(path, options.query), {
      method,
      headers,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
      credentials: 'same-origin',
      cache: 'no-store',
      signal: options.signal,
    });
  } catch (error) {
    if (isAbort(error)) throw error;
    throw new ApiError(0, 'network', 'The server could not be reached.');
  }

  if (!response.ok) {
    const error = await toApiError(response);
    if (response.status === 401 && error.code !== 'invalid_credentials' && options.authRedirect !== false) {
      unauthorizedHandler?.();
    }
    throw error;
  }
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  if (!text) return undefined as T;
  try {
    return JSON.parse(text) as T;
  } catch {
    throw new ApiError(response.status, 'bad_response', 'The answer was not JSON.');
  }
}

const get = <T>(path: string, options?: RequestOptions) => apiRequest<T>('GET', path, options);
const post = <T>(path: string, body?: unknown, options?: RequestOptions) =>
  apiRequest<T>('POST', path, { ...options, body });

const id = (value: string) => encodeURIComponent(value);

/** One account's sources: the signed-in one's own (`null`), or the one the administrator opened. */
export function sourcesOf(userId: string | null) {
  const base = userId === null ? '/me/sources' : `/admin/users/${id(userId)}/sources`;
  const one = (sourceId: string) => `${base}/${id(sourceId)}`;
  return {
    /** The sources, and by name the old shared ones the account may still play. */
    list: (signal?: AbortSignal) => get<{ sources: Source[]; shared: SharedRef[] }>(base, { signal }),
    get: (sourceId: string, signal?: AbortSignal) => get<{ source: Source }>(one(sourceId), { signal }),
    create: (body: NewSource) => post<{ source: Source }>(base, body),
    update: (sourceId: string, body: SourcePatch) => apiRequest<{ source: Source }>('PATCH', one(sourceId), { body }),
    remove: (sourceId: string) => apiRequest<void>('DELETE', one(sourceId)),
    refresh: (sourceId: string) => post<{ source: Source }>(`${one(sourceId)}/refresh`),
    test: (sourceId: string) => post<{ result: SourceTest }>(`${one(sourceId)}/test`),
    /** The stored address and credentials; the server answers only the administrator's routes. */
    reveal: (sourceId: string) => post<StoredConfig>(`${one(sourceId)}/reveal`),
  };
}

export type SourceApi = ReturnType<typeof sourcesOf>;

/** The routes of docs/api.md that the panel uses. */
export const api = {
  health: () => get<{ ok: boolean; apiVersion: number; serverTime: number }>('/health', { authRedirect: false }),
  setupStatus: () => get<{ setupRequired?: boolean }>('/setup', { authRedirect: false }),
  setup: (body: { bootstrapToken: string; username: string; displayName: string; password: PasswordSetup }) =>
    post<{ user: User }>('/setup', body, { authRedirect: false }),
  prelogin: (username: string) => post<{ kdf: Kdf }>('/auth/prelogin', { username }, { authRedirect: false }),
  login: (body: { username: string; authKey: string; device: DeviceInfo }) =>
    post<{ session: Session }>('/auth/login', { ...body, client: 'web' }, { authRedirect: false }),
  codeLogin: (body: { code: string; device: DeviceInfo }) =>
    post<{ session: Session }>('/auth/code-login', { ...body, client: 'web' }, { authRedirect: false }),
  acceptInvite: (body: { code: string; password: PasswordSetup }) =>
    post<{ username: string }>('/auth/accept-invite', body, { authRedirect: false }),
  logout: () => post<void>('/auth/logout', undefined, { authRedirect: false }),
  me: (signal?: AbortSignal) => get<Session>('/me', { signal, authRedirect: false }),
  changePassword: (body: { currentAuthKey: string; password: PasswordSetup }) => post<void>('/me/password', body),

  myDevices: (signal?: AbortSignal) => get<{ devices: Device[] }>('/me/devices', { signal }),
  revokeMyDevice: (deviceId: string) => post<void>(`/me/devices/${id(deviceId)}/revoke`),

  friends: (signal?: AbortSignal) => get<FriendList>('/friends', { signal }),
  createFriendCode: () => post<Code>('/friends/code'),
  deleteFriendCode: () => apiRequest<void>('DELETE', '/friends/code'),
  askFriend: (code: string) => post<{ status: 'pending' | 'accepted'; friend: Person }>('/friends/requests', { code }),
  acceptFriend: (userId: string) => post<void>(`/friends/${id(userId)}/accept`),
  declineFriend: (userId: string) => post<void>(`/friends/${id(userId)}/decline`),
  /** Ends a friendship, or takes a request back. */
  removeFriend: (userId: string) => apiRequest<void>('DELETE', `/friends/${id(userId)}`),

  rooms: (signal?: AbortSignal) => get<RoomList>('/rooms', { signal }),
  room: (roomId: string, signal?: AbortSignal) => get<{ room: Room }>(`/rooms/${id(roomId)}`, { signal }),
  createRoom: (body: { name: string; controlMode: ControlMode }) => post<{ room: Room }>('/rooms', body),
  updateRoom: (roomId: string, body: { name?: string; controlMode?: ControlMode }) =>
    apiRequest<{ room: Room }>('PATCH', `/rooms/${id(roomId)}`, { body }),
  closeRoom: (roomId: string) => post<void>(`/rooms/${id(roomId)}/close`),
  /** Opens the room's WebSocket within half a minute (docs/api.md §4.5). */
  liveTicket: (roomId: string) => post<{ ticket: string; expiresAt: number }>(`/rooms/${id(roomId)}/live-ticket`),
  joinRoom: (roomId: string) => post<{ room: Room }>(`/rooms/${id(roomId)}/join`),
  leaveRoom: (roomId: string) => post<void>(`/rooms/${id(roomId)}/leave`),
  invite: (roomId: string, userId: string) => post<{ room: Room }>(`/rooms/${id(roomId)}/invites`, { userId }),
  /** The owner takes an invitation back; the invited person declines it. */
  deleteInvite: (roomId: string, userId: string) =>
    apiRequest<void>('DELETE', `/rooms/${id(roomId)}/invites/${id(userId)}`),
  removeMember: (roomId: string, userId: string) =>
    apiRequest<void>('DELETE', `/rooms/${id(roomId)}/members/${id(userId)}`),

  dashboard: (signal?: AbortSignal) => get<DashboardData>('/admin/dashboard', { signal }),

  users: (signal?: AbortSignal) => get<{ users: AdminUser[] }>('/admin/users', { signal }),
  createUser: (body: { username: string; displayName: string; role: Role }) =>
    post<{ user: User; invite: Code }>('/admin/users', body),
  updateUser: (userId: string, body: { displayName?: string; role?: Role; disabled?: boolean }) =>
    apiRequest<{ user: User }>('PATCH', `/admin/users/${id(userId)}`, { body }),
  createInvite: (userId: string) => post<{ invite: Code }>(`/admin/users/${id(userId)}/invite`),
  createSigninCode: (userId: string) => post<Code>(`/admin/users/${id(userId)}/signin-codes`),
  revokeUserDevices: (userId: string) => post<{ revoked: number }>(`/admin/users/${id(userId)}/revoke-devices`),

  devices: (signal?: AbortSignal) =>
    get<{ devices: AdminDevice[] }>('/admin/devices', { signal, query: { includeRevoked: true } }),
  revokeDevice: (deviceId: string) => post<void>(`/admin/devices/${id(deviceId)}/revoke`),
  approvePairing: (body: { code: string; userId: string }) =>
    post<{ device: { name: string; platform: string }; user: { id: string; username: string; displayName: string } }>(
      '/admin/pairings',
      body,
    ),

  /** Admin: sources without an owner yet, and how many each account has of its own. */
  sharedSources: (signal?: AbortSignal) =>
    get<{ sources: SharedSource[]; owned: OwnedCount[] }>('/admin/sources', { signal }),
  giveSource: (sourceId: string, ownerId: string) =>
    post<{ moved: number }>(`/admin/sources/${id(sourceId)}/owner`, { ownerId }),

  diagnostics: (
    query: { kind?: string; sourceId?: string; userId?: string; before?: string | null; limit?: number },
    signal?: AbortSignal,
  ) =>
    get<{ events: AdminEvent[]; nextBefore: string | null }>('/admin/diagnostics', {
      signal,
      query: { limit: 50, ...query },
    }),
  audit: (query: { userId?: string; before?: string | null; limit?: number }, signal?: AbortSignal) =>
    get<{ entries: AuditEntry[]; nextBefore: string | null }>('/admin/audit', {
      signal,
      query: { limit: 50, ...query },
    }),
};
