import { useCallback, useEffect, useState, type ReactNode, type RefObject } from 'react';
import './Form.css';

/**
 * After a submit with errors, moves focus to the first invalid field so keyboard and
 * screen-reader users land on what needs fixing. Call the returned function on each attempt.
 */
export function useInvalidFocus(formRef: RefObject<HTMLElement | null>): () => void {
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    if (attempt === 0) return;
    formRef.current?.querySelector<HTMLElement>('[aria-invalid="true"], .fieldset--invalid input')?.focus();
  }, [attempt, formRef]);
  return useCallback(() => setAttempt((n) => n + 1), []);
}

export function FormActions({ children, align = 'end' }: { children: ReactNode; align?: 'start' | 'end' | 'stretch' }) {
  return <div className={`form-actions form-actions--${align}`}>{children}</div>;
}

/** Announces the steps of a long action (deriving a key takes about half a second). */
export function ProgressAnnouncer({ text }: { text: string | null }) {
  return (
    <p className="visually-hidden" role="status" aria-live="polite">
      {text ?? ''}
    </p>
  );
}
