import type {
  AdminDevice,
  AdminEvent,
  AdminSource,
  AdminUser,
  AuditEntry,
  DashboardData,
  Session,
} from '../lib/types';

/** Synthetic data only: example.com / .invalid hosts, made-up names. Shared by the Vitest and Playwright tests. */

export const NOW = Date.now();
const MIN = 60_000;

export const ADMIN: AdminUser = {
  id: 'u-admin',
  username: 'ada',
  displayName: 'Ada',
  role: 'admin',
  disabled: false,
  hasPassword: true,
  createdAt: NOW - 30 * 24 * 60 * MIN,
  activeDevices: 2,
};

export const VIEWER: AdminUser = {
  id: 'u-viewer',
  username: 'zed',
  displayName: 'Zed',
  role: 'user',
  disabled: false,
  hasPassword: true,
  createdAt: NOW - 20 * 24 * 60 * MIN,
  activeDevices: 1,
};

export const SESSION: Session = {
  user: { ...ADMIN },
  device: {
    id: 'd-web',
    userId: ADMIN.id,
    name: 'Firefox on Linux',
    platform: 'web',
    appVersion: '0.1.0',
    createdAt: NOW - 30 * MIN,
    lastSeenAt: NOW - MIN,
    revokedAt: null,
    current: true,
  },
  serverTime: NOW,
};

export const M3U_SOURCE: AdminSource = {
  id: 's-home',
  name: 'Home playlist',
  kind: 'm3u',
  enabled: true,
  position: 0,
  version: 3,
  createdAt: NOW - 10 * 24 * 60 * MIN,
  updatedAt: NOW - 60 * MIN,
  refreshRequestedAt: null,
  display: { host: 'example.com' },
  accessUserIds: [ADMIN.id, VIEWER.id],
  health: {
    lastLoadedAt: NOW - 5 * MIN,
    channels: 1200,
    categories: 30,
    skipped: 2,
    truncated: false,
    lastErrorAt: NOW - 120 * MIN,
    lastErrorCode: 'http_403',
    reports: 14,
  },
  lastTest: { at: NOW - 3 * MIN, outcome: 'ok', httpStatus: 200, latencyMs: 412 },
};

export const XTREAM_SOURCE: AdminSource = {
  id: 's-provider',
  name: 'Provider',
  kind: 'xtream',
  enabled: false,
  position: 1,
  version: 1,
  createdAt: NOW - 5 * 24 * 60 * MIN,
  updatedAt: NOW - 30 * MIN,
  refreshRequestedAt: null,
  display: { host: 'tv.example.com:8080', username: 'de•••' },
  accessUserIds: [ADMIN.id],
  health: null,
  lastTest: null,
};

export const DEVICES: AdminDevice[] = [
  { ...SESSION.device, username: ADMIN.username },
  {
    id: 'd-tv',
    userId: VIEWER.id,
    username: VIEWER.username,
    name: 'Living room TV',
    platform: 'android-tv',
    appVersion: '0.2.0',
    createdAt: NOW - 3 * 24 * 60 * MIN,
    lastSeenAt: NOW - 10 * MIN,
    revokedAt: null,
    current: false,
  },
  {
    id: 'd-phone',
    userId: ADMIN.id,
    username: ADMIN.username,
    name: 'Old phone',
    platform: 'android-phone',
    appVersion: '0.1.0',
    createdAt: NOW - 9 * 24 * 60 * MIN,
    lastSeenAt: NOW - 8 * 24 * 60 * MIN,
    revokedAt: NOW - 7 * 24 * 60 * MIN,
    current: false,
  },
];

export function event(id: string, overrides: Partial<AdminEvent> = {}): AdminEvent {
  return {
    id,
    at: NOW - 10 * MIN,
    kind: 'playback_error',
    sourceId: M3U_SOURCE.id,
    channelKey: 'news.example',
    code: 'network_timeout',
    detail: 'Timed out after 3 retries',
    deviceId: 'd-tv',
    deviceName: 'Living room TV',
    userId: VIEWER.id,
    username: VIEWER.username,
    ...overrides,
  };
}

export function auditEntry(id: string, overrides: Partial<AuditEntry> = {}): AuditEntry {
  return {
    id,
    at: NOW - 15 * MIN,
    actor: { userId: ADMIN.id, username: ADMIN.username, deviceId: 'd-web' },
    action: 'source.create',
    targetType: 'source',
    targetId: M3U_SOURCE.id,
    detail: { name: 'Home playlist' },
    ...overrides,
  };
}

export const DASHBOARD: DashboardData = {
  users: { total: 2, disabled: 0 },
  devices: { active: 2, revoked: 1 },
  sources: { enabled: 1, disabled: 1 },
  lastCatalogChangeAt: NOW - 30 * MIN,
  lastDeviceSeenAt: NOW - MIN,
  recentErrors: [event('e1')],
  recentAudit: [auditEntry('a1')],
  serverTime: NOW,
};

export const KDF = { algorithm: 'PBKDF2-HMAC-SHA256', iterations: 1000, salt: 'AAECAwQFBgcICQoLDA0ODw==' };
