import { LANGUAGE, S } from '../strings';

/** As in the app: every time shown is Turkey's, whatever zone the device is set to. */
const ZONE = 'Europe/Istanbul';

const numberFormat = new Intl.NumberFormat(LANGUAGE);
const relativeFormat = new Intl.RelativeTimeFormat(LANGUAGE, { numeric: 'auto' });
const dateTimeFormat = new Intl.DateTimeFormat(LANGUAGE, {
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  timeZone: ZONE,
});
const timeFormat = new Intl.DateTimeFormat(LANGUAGE, { hour: '2-digit', minute: '2-digit', timeZone: ZONE });

export const formatNumber = (value: number): string => numberFormat.format(value);

export const formatDateTime = (at: number): string => dateTimeFormat.format(at);

export const formatTime = (at: number): string => timeFormat.format(at);

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;
const WEEK = 7 * DAY;
const MONTH = 30.44 * DAY;
const YEAR = 365.25 * DAY;

/** "5 dakika önce", "3 saat sonra", "dün". */
export function formatRelative(at: number, now: number): string {
  const diff = at - now;
  const abs = Math.abs(diff);
  if (abs < 45_000) return S.time.justNow;
  let unit: Intl.RelativeTimeFormatUnit;
  let size: number;
  if (abs < 45 * MINUTE) [unit, size] = ['minute', MINUTE];
  else if (abs < 22 * HOUR) [unit, size] = ['hour', HOUR];
  else if (abs < 6 * DAY) [unit, size] = ['day', DAY];
  else if (abs < 4 * WEEK) [unit, size] = ['week', WEEK];
  else if (abs < 11 * MONTH) [unit, size] = ['month', MONTH];
  else [unit, size] = ['year', YEAR];
  return relativeFormat.format(Math.round(diff / size) || Math.sign(diff), unit);
}

/** "9:05" for a countdown. */
export function formatCountdown(ms: number): string {
  const total = Math.max(0, Math.ceil(ms / 1000));
  const minutes = Math.floor(total / 60);
  const secs = total % 60;
  return `${minutes}:${String(secs).padStart(2, '0')}`;
}

/** "2 sn", "3 dk" for clock differences. */
export function formatSkew(ms: number): string {
  const abs = Math.abs(ms);
  if (abs < 90_000) return S.time.skewSeconds(Math.round(abs / 1000));
  if (abs < 90 * MINUTE) return S.time.skewMinutes(Math.round(abs / MINUTE));
  return S.time.skewHours(Math.round(abs / HOUR));
}

/** A name's first letter for an avatar, capitalised by the panel's language: "ipek" gives "İ". */
export function initial(name: string): string {
  return [...name][0]?.toLocaleUpperCase(LANGUAGE) ?? '?';
}
