import { S } from '../strings';
import { ApiError } from './api';

/**
 * Codes a page explains in its own words, for when one turns up anywhere else: the server's
 * own sentence is English, and is shown only for a code the panel does not know.
 */
const ELSEWHERE: Record<string, string> = {
  account_disabled: S.auth.accountDisabled,
  own_source_missing: S.shared.ownSourceMissing,
  android_only: S.errors.androidOnly,
  already_friends: S.watch.errors.alreadyFriends,
  already_in_room: S.watch.errors.alreadyInRoom,
  already_invited: S.watch.errors.alreadyInvited,
  bad_request: S.errors.badRequest,
  cannot_modify_self: S.users.cannotModifySelf,
  friend_request_limit: S.watch.errors.requestLimit,
  friend_request_pending: S.watch.errors.requestPending,
  invalid_credentials: S.auth.invalidCredentials,
  invalid_friend_code: S.watch.errors.invalidCode,
  pairing_not_found: S.devices.pairNotFound,
  room_closed: S.watch.errors.roomClosed,
  room_full: S.watch.errors.roomFull,
  room_state_changed: S.watch.errors.stateChanged,
  setup_complete: S.setup.complete,
  setup_disabled: S.setup.disabled,
  source_in_use: S.sources.inUse,
  source_limit_reached: S.sources.limitReached,
  user_limit_reached: S.users.limitReached,
  username_taken: S.users.usernameTaken,
};

/** A sentence for the user about a failed request. `overrides` maps API codes to text. */
export function describeError(error: unknown, overrides: Record<string, string> = {}): string {
  if (!(error instanceof ApiError)) {
    if (error instanceof Error && error.name === 'CryptoUnavailable') return S.errors.cryptoUnavailable;
    if (error instanceof Error && error.name === 'UnsupportedKdf') return S.errors.unsupportedKdf;
    return S.errors.generic;
  }
  const override = overrides[error.code];
  if (override !== undefined) return override;
  switch (error.code) {
    case 'network':
      return S.errors.network;
    case 'rate_limited':
      return error.retryAfter === null ? S.errors.rateLimitedUnknown : S.errors.rateLimited(error.retryAfter);
    case 'forbidden':
      return S.errors.forbidden;
    case 'not_found':
      return S.errors.notFound;
    case 'conflict':
      return S.errors.conflict;
    case 'payload_too_large':
      return S.errors.payloadTooLarge;
    case 'validation_failed':
      return S.errors.validation;
    case 'unauthorized':
      return S.errors.sessionExpired;
    case 'bad_response':
      return S.errors.badResponse;
    case 'internal':
      return S.errors.server;
    default:
      if (error.status >= 500) return S.errors.server;
      return ELSEWHERE[error.code] ?? (error.message || S.errors.generic);
  }
}

const REASONS: Record<string, string> = {
  required: S.validation.required,
  too_long: S.validation.too_long,
  too_short: S.validation.too_short,
  invalid: S.validation.invalid,
  not_allowed: S.validation.not_allowed,
};

/**
 * Maps `validation_failed.fields` (dotted request paths) to messages under the form's own
 * field names. `paths` renames request paths to form fields; unmapped paths keep their name.
 */
export function fieldErrors(error: unknown, paths: Record<string, string> = {}): Record<string, string> {
  if (!(error instanceof ApiError) || error.code !== 'validation_failed') return {};
  const result: Record<string, string> = {};
  for (const [path, reason] of Object.entries(error.fields)) {
    const field = paths[path] ?? matchPrefix(path, paths) ?? path;
    if (result[field] === undefined) result[field] = REASONS[reason] ?? S.validation.invalid;
  }
  return result;
}

function matchPrefix(path: string, paths: Record<string, string>): string | undefined {
  for (const [prefix, field] of Object.entries(paths)) {
    if (prefix.endsWith('.*') && path.startsWith(prefix.slice(0, -1))) return field;
  }
  return undefined;
}
