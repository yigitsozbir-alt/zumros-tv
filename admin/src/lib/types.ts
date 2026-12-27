/** Objects of the v1 API (docs/api.md). Times are milliseconds since the epoch. */

export type Role = 'admin' | 'user';
export type Platform = 'android-tv' | 'android-phone' | 'web';

export interface User {
  id: string;
  username: string;
  displayName: string;
  role: Role;
  disabled: boolean;
  hasPassword: boolean;
  createdAt: number;
}

export interface AdminUser extends User {
  activeDevices: number;
}

export interface Device {
  id: string;
  userId: string;
  name: string;
  platform: Platform;
  appVersion: string;
  createdAt: number;
  lastSeenAt: number | null;
  revokedAt: number | null;
  current: boolean;
}

export interface AdminDevice extends Device {
  username: string;
}

export interface Session {
  user: User;
  device: Device;
  serverTime: number;
}

export interface DeviceInfo {
  name: string;
  platform: Platform;
  appVersion: string;
}

export interface Kdf {
  algorithm: string;
  iterations: number;
  salt: string;
}

export interface PasswordSetup {
  salt: string;
  iterations: number;
  authKey: string;
}

export interface Code {
  code: string;
  expiresAt: number;
}

export type SourceKind = 'm3u' | 'xtream';

export interface SourceHealth {
  lastLoadedAt?: number | null;
  channels?: number | null;
  categories?: number | null;
  skipped?: number | null;
  truncated?: boolean | null;
  lastErrorAt?: number | null;
  lastErrorCode?: string | null;
  reports?: number | null;
}

export type TestOutcome =
  | 'ok'
  | 'auth_failed'
  | 'http_error'
  | 'unreachable'
  | 'timeout'
  | 'invalid_content'
  | 'blocked_address';

export interface SourceTest {
  at: number;
  outcome: TestOutcome | string;
  httpStatus?: number | null;
  latencyMs?: number | null;
  detail?: string | null;
}

/** One account's source, without its address and credentials. */
export interface Source {
  id: string;
  name: string;
  kind: SourceKind;
  enabled: boolean;
  position: number;
  version: number;
  createdAt: number;
  updatedAt: number;
  refreshRequestedAt: number | null;
  display: { host: string; username?: string | null };
  health: SourceHealth | null;
  lastTest: SourceTest | null;
}

/** A source from before sources had owners; the administrator hands it to one account. */
export interface SharedSource extends Source {
  accessUserIds: string[];
}

/** The same source as the accounts that may still play it see it. */
export interface SharedRef {
  id: string;
  name: string;
  enabled: boolean;
}

export interface OwnedCount {
  userId: string;
  total: number;
  enabled: number;
}

export interface NewSource {
  name: string;
  kind: SourceKind;
  m3u?: { url: string };
  xtream?: { server: string; username: string; password: string };
  enabled?: boolean;
}

/** What a source's address and credentials are stored as; shown to the administrator on request. */
export interface StoredConfig {
  m3u?: { url: string };
  xtream?: { server: string; username: string; password: string };
}

export interface SourcePatch {
  name?: string;
  enabled?: boolean;
  position?: number;
  m3u?: { url: string };
  xtream?: { server?: string; username?: string; password?: string };
}

export type EventKind = 'playback_error' | 'playlist_error' | 'playlist_loaded';

export interface AdminEvent {
  id: string;
  at: number;
  kind: EventKind | string;
  sourceId?: string | null;
  sourceName?: string | null;
  channelKey?: string | null;
  code?: string | null;
  detail?: string | null;
  stats?: { channels?: number; categories?: number; skipped?: number; truncated?: boolean } | null;
  deviceId: string;
  deviceName: string;
  userId: string;
  username: string;
}

export interface AuditEntry {
  id: string;
  at: number;
  actor: { userId: string; username: string; deviceId?: string | null } | null;
  action: string;
  targetType?: string | null;
  targetId?: string | null;
  /** The other account an administrator's entry is about. */
  account?: { userId: string; username: string | null } | null;
  detail?: Record<string, unknown> | null;
}

export interface DashboardData {
  users: { total: number; disabled: number };
  devices: { active: number; revoked: number };
  sources: { enabled: number; disabled: number };
  lastCatalogChangeAt: number | null;
  lastDeviceSeenAt: number | null;
  recentErrors: AdminEvent[];
  recentAudit: AuditEntry[];
  serverTime: number;
}

export interface Page<T> {
  items: T[];
  nextBefore: string | null;
}

// ---- Watch Party (docs/api.md §4.5) ----

export interface Person {
  userId: string;
  name: string;
}

export interface FriendList {
  friends: (Person & { since: number })[];
  incoming: (Person & { at: number })[];
  outgoing: (Person & { at: number })[];
  codeExpiresAt: number | null;
}

export type ControlMode = 'owner' | 'members';

/** A channel as a room knows it: never an address, a source or a number. */
export interface RoomChannel {
  name: string;
  tvgId?: string;
}

export interface RoomMember extends Person {
  role: 'owner' | 'member';
  /** Known only over the room's live connection. */
  online?: boolean;
}

export interface Room {
  id: string;
  name: string;
  ownerId: string;
  controlMode: ControlMode;
  expiresAt: number;
  channel: RoomChannel | null;
  rev: number;
  channelBy: string | null;
  members: RoomMember[];
  /** Only in answers to the owner. */
  invited?: Person[];
}

export interface RoomInvite {
  roomId: string;
  from: Person;
  at: number;
}

export interface RoomList {
  room: Room | null;
  invites: RoomInvite[];
}

export interface ChatMessage {
  id: string;
  userId: string;
  text: string;
  at: number;
  clientMsgId: string;
}

/** What the room's WebSocket sends. */
export type RoomEvent =
  | { type: 'hello'; you: string; serverTime: number; room: Room; messages: ChatMessage[] }
  | { type: 'room'; room: Room }
  | ({ type: 'chat' } & ChatMessage)
  | { type: 'reaction'; userId: string; emoji: string; at: number }
  | { type: 'channel'; channel: RoomChannel; rev: number; userId: string; at: number }
  | { type: 'error'; code: string; fields?: Record<string, string>; clientMsgId?: string };
