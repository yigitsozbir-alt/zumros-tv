import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { S } from '../strings';
import { Icon } from './Icon';
import './Toast.css';

type ToastTone = 'success' | 'error' | 'info';

interface ToastItem {
  id: number;
  tone: ToastTone;
  message: string;
}

export interface Toaster {
  success: (message: string) => void;
  error: (message: string) => void;
  info: (message: string) => void;
}

const ToastContext = createContext<Toaster | null>(null);

const DURATION: Record<ToastTone, number> = { success: 5000, info: 5000, error: 8000 };

export function ToastProvider({ children }: { children: ReactNode }) {
  const [items, setItems] = useState<ToastItem[]>([]);
  const nextId = useRef(1);
  const timers = useRef(new Map<number, ReturnType<typeof setTimeout>>());

  const dismiss = useCallback((id: number) => {
    setItems((list) => list.filter((t) => t.id !== id));
    const timer = timers.current.get(id);
    if (timer) clearTimeout(timer);
    timers.current.delete(id);
  }, []);

  const push = useCallback(
    (tone: ToastTone, message: string) => {
      const id = nextId.current++;
      // At most three at a time; the oldest goes first.
      setItems((list) => [...list.slice(-2), { id, tone, message }]);
      timers.current.set(
        id,
        setTimeout(() => dismiss(id), DURATION[tone]),
      );
    },
    [dismiss],
  );

  useEffect(() => {
    const map = timers.current;
    return () => {
      for (const timer of map.values()) clearTimeout(timer);
    };
  }, []);

  const toaster = useMemo<Toaster>(
    () => ({
      success: (m) => push('success', m),
      error: (m) => push('error', m),
      info: (m) => push('info', m),
    }),
    [push],
  );

  return (
    <ToastContext.Provider value={toaster}>
      {children}
      {createPortal(
        <div className="toasts" role="region" aria-label={S.common.notifications}>
          <div aria-live="polite" aria-atomic="false" className="toasts__list">
            {items.map((t) => (
              <div key={t.id} className={`toast toast--${t.tone}`}>
                <Icon
                  name={t.tone === 'success' ? 'checkCircle' : t.tone === 'error' ? 'alertCircle' : 'info'}
                  size={20}
                  className="toast__icon"
                />
                <p className="toast__message">{t.message}</p>
                <button
                  type="button"
                  className="toast__close"
                  onClick={() => dismiss(t.id)}
                  aria-label={S.common.dismiss}
                >
                  <Icon name="close" size={16} />
                </button>
              </div>
            ))}
          </div>
        </div>,
        document.body,
      )}
    </ToastContext.Provider>
  );
}

export function useToast(): Toaster {
  const value = useContext(ToastContext);
  if (!value) throw new Error('useToast needs a ToastProvider');
  return value;
}
