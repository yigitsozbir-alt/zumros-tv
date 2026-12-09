import { useEffect, useId, useRef, useState } from 'react';
import { formatCode } from '../lib/codes';
import { formatCountdown, formatDateTime } from '../lib/format';
import { useNow } from '../lib/hooks';
import { S } from '../strings';
import { Button } from './Button';
import './CodeReveal.css';

function useCopy(): [boolean, (text: string) => Promise<boolean>] {
  const [copied, setCopied] = useState(false);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);
  useEffect(
    () => () => {
      if (timer.current) clearTimeout(timer.current);
    },
    [],
  );
  const copy = async (text: string) => {
    try {
      await navigator.clipboard.writeText(text);
    } catch {
      return false;
    }
    setCopied(true);
    if (timer.current) clearTimeout(timer.current);
    timer.current = setTimeout(() => setCopied(false), 2000);
    return true;
  };
  return [copied, copy];
}

/** A one-time code in large type, with a copy button. */
export function CodeReveal({ code, label }: { code: string; label: string }) {
  const [copied, copy] = useCopy();
  const [failed, setFailed] = useState(false);
  const formatted = formatCode(code);
  const labelId = useId();
  return (
    <div className="code-reveal">
      <span className="code-reveal__label" id={labelId}>
        {label}
      </span>
      <div className="code-reveal__row">
        <output className="code-reveal__code" aria-labelledby={labelId} data-testid="revealed-code">
          {formatted}
        </output>
        <Button
          variant="secondary"
          size="sm"
          icon={copied ? 'check' : 'copy'}
          onClick={async () => setFailed(!(await copy(formatted)))}
        >
          {copied ? S.common.copied : S.common.copy}
        </Button>
      </div>
      {failed ? <p className="code-reveal__hint">{S.common.copyFailed}</p> : null}
    </div>
  );
}

/** A read-only value, such as a link, with a copy button. */
export function CopyField({ label, value }: { label: string; value: string }) {
  const id = useId();
  const [copied, copy] = useCopy();
  const [failed, setFailed] = useState(false);
  const inputRef = useRef<HTMLInputElement>(null);
  return (
    <div className="field">
      <label className="field__label" htmlFor={id}>
        {label}
      </label>
      <div className="copy-field">
        <input
          id={id}
          ref={inputRef}
          className="input input--mono copy-field__input"
          value={value}
          readOnly
          onFocus={(e) => e.target.select()}
        />
        <Button
          variant="secondary"
          icon={copied ? 'check' : 'copy'}
          onClick={async () => {
            const ok = await copy(value);
            setFailed(!ok);
            if (!ok) inputRef.current?.select();
          }}
        >
          {copied ? S.common.copied : S.common.copy}
        </Button>
      </div>
      {failed ? <p className="field__hint">{S.common.copyFailed}</p> : null}
    </div>
  );
}

/** "Expires in 9:41", then "Expired"; the absolute time is in the tooltip. */
export function ExpiryCountdown({ expiresAt }: { expiresAt: number }) {
  const now = useNow();
  const left = expiresAt - now;
  return (
    <span className={`expiry${left <= 0 ? ' expiry--expired' : ''}`} title={formatDateTime(expiresAt)}>
      {left <= 0 ? S.time.expired : S.time.expiresIn(formatCountdown(left))}
    </span>
  );
}
