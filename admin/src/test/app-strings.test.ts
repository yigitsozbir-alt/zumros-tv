import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { S } from '../strings';

const APP_STRINGS = resolve(import.meta.dirname, '../../../app/src/main/res/values/strings.xml');

function appString(name: string): string {
  const xml = readFileSync(APP_STRINGS, 'utf8');
  const match = new RegExp(`<string name="${name}">([^<]*)</string>`).exec(xml);
  if (!match) throw new Error(`The app has no string named ${name}`);
  return match[1];
}

// The pairing screen sends the administrator to this panel, so it has to use the panel's own names.
describe('the app’s pairing screen', () => {
  it.each(['pairing_instructions', 'pairing_instructions_phone'])('%s names the panel’s page and section', (name) => {
    const text = appString(name);
    expect(text).toContain(`${S.nav.devices} sayfasını aç`);
    expect(text).toContain(`${S.devices.pairTitle} bölümüne`);
  });
});
