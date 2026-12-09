let override: (() => number) | undefined;

/** Milliseconds since the Unix epoch. Every time the API stores or compares comes from here. */
export function now(): number {
  return override === undefined ? Date.now() : override();
}

/**
 * Replaces the clock; `undefined` restores `Date.now`. Only tests call it: nothing reachable
 * from a request can, so production always uses the real time.
 */
export function setClock(clock: (() => number) | undefined): void {
  override = clock;
}
