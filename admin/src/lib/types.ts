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

export interface AdminSource {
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
  accessUserIds: string[];
  health: SourceHealth | null;
  lastTest: SourceTest | null;
}

export interface NewSource {
  name: string;
  kind: SourceKind;
  m3u?: { url: string };
  xtream?: { server: string; username: string; password: string };
  enabled?: boolean;
  accessUserIds?: string[];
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
