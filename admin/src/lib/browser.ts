import { S } from '../strings';
import type { DeviceInfo } from './types';

export const PANEL_VERSION: string = __APP_VERSION__;

/** A short name for this browser, such as "Firefox on Windows", for the device list. */
export function browserDeviceName(userAgent: string = navigator.userAgent): string {
  const ua = userAgent;
  const browser = /Edg(e|A|iOS)?\//.test(ua)
    ? 'Edge'
    : /OPR\/|Opera/.test(ua)
      ? 'Opera'
      : /SamsungBrowser\//.test(ua)
        ? 'Samsung Internet'
        : /Firefox\/|FxiOS\//.test(ua)
          ? 'Firefox'
          : /Chrome\/|CriOS\/|Chromium\//.test(ua)
            ? 'Chrome'
            : /Safari\//.test(ua)
              ? 'Safari'
              : S.auth.genericBrowser;
  const os = /Android/i.test(ua)
    ? 'Android'
    : /iPhone|iPad|iPod/i.test(ua)
      ? 'iOS'
      : /CrOS/.test(ua)
        ? 'ChromeOS'
        : /Mac OS X|Macintosh/i.test(ua)
          ? 'macOS'
          : /Windows/i.test(ua)
            ? 'Windows'
            : /Linux/i.test(ua)
              ? 'Linux'
              : '';
  return (os ? S.auth.deviceName(browser, os) : browser).slice(0, 60);
}

export function webDeviceInfo(): DeviceInfo {
  return { name: browserDeviceName(), platform: 'web', appVersion: PANEL_VERSION };
}
