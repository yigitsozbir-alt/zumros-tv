import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { Link, matchPath, navigate, normalizePath, useLocation } from './router';

function Where() {
  const location = useLocation();
  return (
    <p data-testid="where">
      {location.pathname}
      {location.search}
    </p>
  );
}

describe('matchPath', () => {
  it('matches static and parameter segments', () => {
    expect(matchPath('/', '/')).toEqual({});
    expect(matchPath('/sources', '/sources')).toEqual({});
    expect(matchPath('/sources', '/sources/')).toEqual({});
    expect(matchPath('/sources/:id', '/sources/abc-123')).toEqual({ id: 'abc-123' });
    expect(matchPath('/sources/:id', '/sources/a%20b')).toEqual({ id: 'a b' });
  });

  it('does not match other shapes', () => {
    expect(matchPath('/sources/:id', '/sources')).toBeNull();
    expect(matchPath('/sources/:id', '/sources/a/b')).toBeNull();
    expect(matchPath('/users', '/sources')).toBeNull();
    expect(matchPath('/sources/:id', '/sources/%E0%A4%A')).toBeNull();
  });

  it('normalizes trailing slashes', () => {
    expect(normalizePath('/sources///')).toBe('/sources');
    expect(normalizePath('/')).toBe('/');
    expect(normalizePath('')).toBe('/');
  });
});

describe('navigation', () => {
  it('pushes and replaces history entries and re-renders', () => {
    window.history.replaceState(null, '', '/');
    render(<Where />);
    const length = window.history.length;

    act(() => navigate('/users'));
    expect(screen.getByTestId('where')).toHaveTextContent('/users');
    expect(window.history.length).toBe(length + 1);

    act(() => navigate('/invite?code=X', { replace: true }));
    expect(screen.getByTestId('where')).toHaveTextContent('/invite?code=X');
    expect(window.history.length).toBe(length + 1);
  });

  it('follows the browser back button', async () => {
    window.history.replaceState(null, '', '/');
    render(<Where />);
    act(() => navigate('/devices'));
    await act(async () => {
      window.history.back();
      await new Promise((resolve) => window.addEventListener('popstate', resolve, { once: true }));
    });
    expect(screen.getByTestId('where')).toHaveTextContent(/^\/$/);
  });

  it('handles plain clicks on links in the page and leaves modified clicks to the browser', async () => {
    window.history.replaceState(null, '', '/');
    const user = userEvent.setup();
    render(
      <>
        <Link to="/audit">Audit</Link>
        <Where />
      </>,
    );
    const link = screen.getByRole('link', { name: 'Audit' });
    expect(link).toHaveAttribute('href', '/audit');

    await user.click(link);
    expect(screen.getByTestId('where')).toHaveTextContent('/audit');

    act(() => navigate('/'));
    let preventedByLink: boolean | null = null;
    document.addEventListener(
      'click',
      (event) => {
        preventedByLink = event.defaultPrevented;
        event.preventDefault(); // jsdom cannot open a new tab
      },
      { once: true },
    );
    link.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, ctrlKey: true, button: 0 }));
    expect(preventedByLink).toBe(false);
    expect(screen.getByTestId('where')).toHaveTextContent(/^\/$/);
  });
});
