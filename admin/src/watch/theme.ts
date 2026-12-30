import { useEffect, useLayoutEffect } from 'react';
import { S } from '../strings';

const COLOR = '#101012';

/**
 * Watch Party's own colours, for as long as one of its pages is shown: on the document, so the
 * dialogs and notices that live outside the page wear them too. Added to a phone's home screen
 * from here, the page gets Watch Party's name and sign.
 */
export function useWatchTheme(active = true): void {
  useLayoutEffect(() => {
    if (!active) return;
    const root = document.documentElement;
    const color = document.querySelector<HTMLMetaElement>('meta[name="theme-color"]');
    const before = color?.content;
    root.dataset.theme = 'watch';
    if (color) color.content = COLOR;
    const added = [
      element('meta', { name: 'apple-mobile-web-app-title', content: S.watch.name }),
      element('meta', { name: 'apple-mobile-web-app-capable', content: 'yes' }),
      element('link', { rel: 'apple-touch-icon', href: '/watch-party-180.png' }),
    ];
    document.head.append(...added);
    return () => {
      delete root.dataset.theme;
      if (color && before) color.content = before;
      for (const node of added) node.remove();
    };
  }, [active]);
}

function element(tag: 'meta' | 'link', attributes: Record<string, string>): HTMLElement {
  const node = document.createElement(tag);
  for (const [name, value] of Object.entries(attributes)) node.setAttribute(name, value);
  return node;
}

/**
 * Keeps `--visible-height` at what the on-screen keyboard leaves free. Safari lays the page out
 * behind the keyboard, so without this the message field would sit under it.
 */
export function useVisibleHeight(): void {
  useEffect(() => {
    const viewport = window.visualViewport;
    if (!viewport) return;
    const root = document.documentElement;
    const apply = () => {
      root.style.setProperty('--visible-height', `${Math.round(viewport.height)}px`);
      root.style.setProperty('--visible-top', `${Math.round(viewport.offsetTop)}px`);
    };
    apply();
    viewport.addEventListener('resize', apply);
    viewport.addEventListener('scroll', apply);
    return () => {
      viewport.removeEventListener('resize', apply);
      viewport.removeEventListener('scroll', apply);
      root.style.removeProperty('--visible-height');
      root.style.removeProperty('--visible-top');
    };
  }, []);
}
