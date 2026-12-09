import { useEffect, useState, type ReactNode } from 'react';
import { ApiError } from '../lib/api';
import { describeError } from '../lib/errors';
import { S } from '../strings';
import './Alert.css';
import { Button } from './Button';
import { Icon, type IconName } from './Icon';

export type AlertTone = 'info' | 'success' | 'warning' | 'error';

const ICONS: Record<AlertTone, IconName> = {
  info: 'info',
  success: 'checkCircle',
  warning: 'alert',
  error: 'alertCircle',
};

export interface AlertProps {
  tone?: AlertTone;
  title?: ReactNode;
  children?: ReactNode;
  action?: ReactNode;
  icon?: IconName;
  onDismiss?: () => void;
}

export function Alert({ tone = 'info', title, children, action, icon, onDismiss }: AlertProps) {
  return (
    <div className={`alert alert--${tone}`} role={tone === 'error' ? 'alert' : 'status'}>
      <Icon name={icon ?? ICONS[tone]} size={20} className="alert__icon" />
      <div className="alert__content">
        {title ? <p className="alert__title">{title}</p> : null}
        {children ? <div className="alert__body">{children}</div> : null}
        {action ? <div className="alert__action">{action}</div> : null}
      </div>
      {onDismiss ? (
        <Button variant="ghost" size="sm" icon="close" iconOnly onClick={onDismiss} className="alert__dismiss">
          {S.common.dismiss}
        </Button>
      ) : null}
    </div>
  );
}

/** Seconds left until `retryAfter` from when the error arrived; updates every second. */
function useRetryCountdown(error: unknown): number | null {
  const retryAfter = error instanceof ApiError && error.code === 'rate_limited' ? error.retryAfter : null;
  const [deadline] = useState(() => (retryAfter === null ? null : Date.now() + retryAfter * 1000));
  const [left, setLeft] = useState(retryAfter);
  useEffect(() => {
    if (deadline === null) return;
    const timer = setInterval(() => {
      const seconds = Math.max(0, Math.ceil((deadline - Date.now()) / 1000));
      setLeft(seconds);
      if (seconds === 0) clearInterval(timer);
    }, 1000);
    return () => clearInterval(timer);
  }, [deadline]);
  return left;
}

/**
 * The error of a form or action, in words. A rate limit counts down to when the user may
 * try again. Give it a `key` that changes per error so the countdown restarts.
 */
export function ErrorMessage({ error, overrides }: { error: unknown; overrides?: Record<string, string> }) {
  const left = useRetryCountdown(error);
  const text =
    left === null ? describeError(error, overrides) : left > 0 ? S.errors.rateLimited(left) : S.errors.rateLimitedNow;
  return <Alert tone="error">{text}</Alert>;
}

/** A failed page or section load, with a way to try again. */
export function LoadError({ error, onRetry }: { error: unknown; onRetry: () => void }) {
  return (
    <Alert
      tone="error"
      title={S.errors.loadFailed}
      action={
        <Button size="sm" variant="secondary" icon="refresh" onClick={onRetry}>
          {S.common.retry}
        </Button>
      }
    >
      {describeError(error)}
    </Alert>
  );
}
