import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { pbkdf2Sync } from 'node:crypto';
import { App } from '../App';

/** Renders the whole panel at `path`, as a browser opening that address. */
export function renderApp(path: string) {
  window.history.replaceState(null, '', path);
  const user = userEvent.setup();
  const result = render(<App />);
  return { user, ...result };
}

/** The page's h1, once the page has loaded. */
export const findHeading = (name: string | RegExp) => screen.findByRole('heading', { level: 1, name });

/** An independent PBKDF2-HMAC-SHA256 from Node, to check what the panel sends. */
export function nodeAuthKey(password: string, saltBase64: string, iterations: number): string {
  return pbkdf2Sync(Buffer.from(password, 'utf8'), Buffer.from(saltBase64, 'base64'), iterations, 32, 'sha256').toString(
    'base64',
  );
}
