import { S } from '../strings';
import type { AuditEntry, Platform, SourceTest } from './types';

export type Tone = 'neutral' | 'accent' | 'success' | 'warning' | 'error';

export function outcomeLabel(outcome: string): string {
  return S.outcomes[outcome]?.label ?? outcome;
}

export function outcomeExplanation(test: Pick<SourceTest, 'outcome' | 'httpStatus'>): string {
  const known = S.outcomes[test.outcome];
  if (!known) return test.outcome;
  if (test.outcome === 'http_error' && test.httpStatus) {
    return `${S.sources.httpStatus(test.httpStatus)}. ${known.body}`;
  }
  return known.body;
}

export function outcomeTone(outcome: string): Tone {
  if (outcome === 'ok') return 'success';
  if (outcome === 'blocked_address' || outcome === 'timeout') return 'warning';
  return 'error';
}

/** A plain-language explanation of a device-reported code, or null when unknown. */
export function explainDeviceCode(code: string | null | undefined): string | null {
  if (!code) return null;
  const known = S.deviceCodes[code];
  if (known) return known;
  const http = /^http_(\d{3})$/.exec(code);
  if (http) return S.httpCode(http[1] as string);
  const signing = /^sign\.(metadata|token|stream)\.([a-z_]+)(?:\.(\d{3}))?$/.exec(code);
  if (signing) return explainSigning(signing[1] as string, signing[2] as string, signing[3]);
  return null;
}

function explainSigning(stage: string, kind: string, status: string | undefined): string | null {
  const T = S.signing;
  if (stage === 'stream') {
    if (kind === 'http' && status) return T.streamRefused(status);
    if (kind === 'renewals') return T.renewals;
    return null;
  }
  const service = T.service[stage] as string;
  switch (kind) {
    case 'network':
      return T.network(T.serviceDative[stage] as string);
    case 'timeout':
      return T.timeout(service);
    case 'http':
      return status ? T.http(service, status) : null;
    case 'invalid_json':
      return T.invalidJson(service);
    case 'too_large':
      return T.tooLarge(service);
    case 'not_successful':
      return T.notSuccessful(service);
    case 'insecure':
      return T.insecure;
    case 'region_blocked':
      return T.regionBlocked;
    case 'no_stream_address':
      return T.noStreamAddress;
    case 'invalid_signed_address':
      return T.invalidSignedAddress;
    default:
      return null;
  }
}

export function eventKindLabel(kind: string): string {
  switch (kind) {
    case 'playback_error':
      return S.diagnostics.kindPlaybackError;
    case 'playlist_error':
      return S.diagnostics.kindPlaylistError;
    case 'playlist_loaded':
      return S.diagnostics.kindPlaylistLoaded;
    default:
      return kind;
  }
}

export function eventKindTone(kind: string): Tone {
  if (kind === 'playlist_loaded') return 'success';
  if (kind === 'playlist_error') return 'warning';
  return 'error';
}

export function auditActionLabel(action: string): string {
  return S.audit.actions[action] ?? action;
}

/** Who did it. A restore is written by the deploy that carries it out, not by a person signed in. */
export function auditActorLabel({ actor, action }: Pick<AuditEntry, 'actor' | 'action'>): string {
  if (actor) return `@${actor.username}`;
  return action === 'database.restore' ? S.audit.server : S.audit.anonymous;
}

export function platformLabel(platform: Platform | string): string {
  switch (platform) {
    case 'android-tv':
      return S.devices.platformTv;
    case 'android-phone':
      return S.devices.platformPhone;
    case 'web':
      return S.devices.platformWeb;
    default:
      return platform;
  }
}
