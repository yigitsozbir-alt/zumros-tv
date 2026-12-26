import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { api, isApiError, setUnauthorizedHandler } from '../lib/api';
import { navigate } from '../lib/router';
import type { Session } from '../lib/types';

export type AuthState =
  | { status: 'checking' }
  | { status: 'error'; error: unknown }
  | { status: 'signed-out' }
  | { status: 'signed-in'; session: Session };

export type AuthNotice = 'expired' | 'signed-out' | null;

interface AuthContextValue {
  state: AuthState;
  /** Why the user is on the sign-in page, if it wasn't their choice to go there. */
  notice: AuthNotice;
  signedIn: (session: Session) => void;
  signOut: () => Promise<void>;
  /** The session stopped working (revoked, expired): back to sign-in. */
  sessionEnded: () => void;
  retry: () => void;
  rememberReturnTo: (path: string) => void;
  takeReturnTo: () => string;
  /** True while signing in leads back to Watch Party, whose look the page then wears. */
  forWatch: () => boolean;
}

const AuthContext = createContext<AuthContextValue | null>(null);

const SIGN_IN = '/sign-in';
const WATCH = '/watch';

const isWatchPath = (path: string | null): boolean => path === WATCH || path?.startsWith(`${WATCH}/`) === true;

export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>({ status: 'checking' });
  const [notice, setNotice] = useState<AuthNotice>(null);
  const [attempt, setAttempt] = useState(0);
  // Kept in memory only: addresses of panel pages never go into the URL or storage.
  const returnTo = useRef<string | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    api.me(controller.signal).then(
      (session) => setState({ status: 'signed-in', session }),
      (error: unknown) => {
        if (controller.signal.aborted) return;
        if (isApiError(error) && error.status === 401) setState({ status: 'signed-out' });
        else setState({ status: 'error', error });
      },
    );
    return () => controller.abort();
  }, [attempt]);

  const rememberReturnTo = useCallback((path: string) => {
    if (path !== SIGN_IN) returnTo.current = path;
  }, []);

  const stateRef = useRef(state);
  useEffect(() => {
    stateRef.current = state;
  }, [state]);

  const sessionEnded = useCallback(() => {
    if (stateRef.current.status === 'signed-in') {
      rememberReturnTo(window.location.pathname + window.location.search);
      setNotice('expired');
    }
    stateRef.current = { status: 'signed-out' };
    setState({ status: 'signed-out' });
    navigate(SIGN_IN, { replace: true });
  }, [rememberReturnTo]);

  useEffect(() => {
    setUnauthorizedHandler(sessionEnded);
    return () => setUnauthorizedHandler(null);
  }, [sessionEnded]);

  const signedIn = useCallback((session: Session) => {
    setNotice(null);
    setState({ status: 'signed-in', session });
  }, []);

  const signOut = useCallback(async () => {
    try {
      await api.logout();
    } catch {
      // Signed out either way: the cookie is gone or the session already ended.
    }
    // The next account's rooms and sources are not this one's: only the area is kept.
    returnTo.current = isWatchPath(window.location.pathname) ? WATCH : null;
    setNotice('signed-out');
    setState({ status: 'signed-out' });
    navigate(SIGN_IN, { replace: true });
  }, []);

  const value = useMemo<AuthContextValue>(
    () => ({
      state,
      notice,
      signedIn,
      signOut,
      sessionEnded,
      retry: () => {
        setState({ status: 'checking' });
        setAttempt((n) => n + 1);
      },
      rememberReturnTo,
      takeReturnTo: () => {
        const path = returnTo.current ?? '/';
        returnTo.current = null;
        return path;
      },
      forWatch: () => isWatchPath(window.location.pathname) || isWatchPath(returnTo.current),
    }),
    [state, notice, signedIn, signOut, sessionEnded, rememberReturnTo],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const value = useContext(AuthContext);
  if (!value) throw new Error('useAuth needs an AuthProvider');
  return value;
}

/** The signed-in session; only for pages behind sign-in. */
export function useSession(): Session {
  const { state } = useAuth();
  if (state.status !== 'signed-in') throw new Error('useSession outside a signed-in page');
  return state.session;
}
