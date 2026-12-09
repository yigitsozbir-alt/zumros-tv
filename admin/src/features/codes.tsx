import { useEffect, useRef, useState } from 'react';
import { Alert, ErrorMessage } from '../components/Alert';
import { Button } from '../components/Button';
import { CodeReveal, CopyField, ExpiryCountdown } from '../components/CodeReveal';
import { Dialog } from '../components/Dialog';
import { SelectField } from '../components/Field';
import { Loading } from '../components/Spinner';
import { api } from '../lib/api';
import { formatCode } from '../lib/codes';
import { formatDateTime } from '../lib/format';
import type { AdminUser, Code } from '../lib/types';
import { S } from '../strings';
import './codes.css';

export function inviteLink(code: string): string {
  return `${window.location.origin}/invite?code=${encodeURIComponent(formatCode(code))}`;
}

/** An invite or reset code, shown once, with its link. */
export function InviteResult({ invite, displayName }: { invite: Code; displayName: string }) {
  return (
    <div className="code-result">
      <p>{S.users.inviteFor(displayName)}</p>
      <CodeReveal code={invite.code} label={S.users.inviteTitle} />
      <p className="code-result__meta">{S.users.inviteExpires(formatDateTime(invite.expiresAt))}</p>
      <CopyField label={S.users.inviteLink} value={inviteLink(invite.code)} />
      <Alert tone="warning">{S.users.inviteOnce}</Alert>
    </div>
  );
}

function SigninResult({ code, displayName }: { code: Code; displayName: string }) {
  return (
    <div className="code-result">
      <p className="code-result__for">{S.users.signinFor(displayName)}</p>
      <CodeReveal code={code.code} label={S.users.signinTitle} />
      <p className="code-result__meta">
        <ExpiryCountdown expiresAt={code.expiresAt} /> · {S.users.signinOnce}
      </p>
      <Alert tone="info" icon="tv">
        {S.users.signinHow}
      </Alert>
    </div>
  );
}

export type SigninTarget =
  | { kind: 'self'; displayName: string }
  | { kind: 'user'; id: string; displayName: string }
  | { kind: 'pick'; users: AdminUser[] };

/**
 * Creates a sign-in code and shows it once. With a fixed target the code is created as soon
 * as the dialog opens; with `pick` the admin chooses the account first.
 */
export function SigninCodeDialog({ target, onClose }: { target: SigninTarget; onClose: () => void }) {
  const selectable = target.kind === 'pick' ? target.users.filter((u) => !u.disabled) : [];
  const [picked, setPicked] = useState(
    () => (selectable.find((u) => u.role === 'user') ?? selectable[0])?.id ?? '',
  );
  const [state, setState] = useState<
    { phase: 'idle' } | { phase: 'busy' } | { phase: 'done'; code: Code; name: string } | { phase: 'error'; error: unknown; id: number }
  >({ phase: 'idle' });
  const started = useRef(false);
  const mounted = useRef(true);
  useEffect(
    () => () => {
      mounted.current = false;
    },
    [],
  );

  const create = async () => {
    let name: string;
    let request: Promise<Code>;
    if (target.kind === 'self') {
      name = target.displayName;
      request = api.mySigninCode();
    } else {
      const userId = target.kind === 'user' ? target.id : picked;
      name = target.kind === 'user' ? target.displayName : (selectable.find((u) => u.id === picked)?.displayName ?? '');
      request = api.createSigninCode(userId);
    }
    setState({ phase: 'busy' });
    try {
      const code = await request;
      if (mounted.current) setState({ phase: 'done', code, name });
    } catch (error) {
      if (mounted.current) setState({ phase: 'error', error, id: Date.now() });
    }
  };

  useEffect(() => {
    // Once per opening, also under React's development double effects.
    if (target.kind === 'pick' || started.current) return;
    started.current = true;
    void create();
  }, []);

  const busy = state.phase === 'busy';
  const choosing = target.kind === 'pick' && state.phase !== 'done';
  return (
    <Dialog
      key={choosing ? 'choose' : 'result'}
      open
      onClose={onClose}
      title={S.users.signinTitle}
      size="md"
      dismissible={!busy}
      footer={
        choosing ? (
          <>
            <Button variant="secondary" onClick={onClose} disabled={busy}>
              {S.common.cancel}
            </Button>
            <Button variant="primary" icon="key" onClick={create} loading={busy} disabled={!picked}>
              {S.dashboard.createSigninCode}
            </Button>
          </>
        ) : (
          <Button variant="primary" onClick={onClose} disabled={busy}>
            {S.common.done}
          </Button>
        )
      }
    >
      {state.phase === 'error' ? <ErrorMessage key={state.id} error={state.error} /> : null}
      {choosing ? (
        <SelectField
          label={S.users.columnUser}
          value={picked}
          onChange={setPicked}
          options={selectable.map((u) => ({ value: u.id, label: `${u.displayName} (@${u.username})` }))}
        />
      ) : null}
      {state.phase === 'busy' && !choosing ? <Loading label={S.users.signinCreating} /> : null}
      {state.phase === 'error' && !choosing ? (
        <Button variant="secondary" icon="refresh" onClick={create}>
          {S.common.retry}
        </Button>
      ) : null}
      {state.phase === 'done' ? <SigninResult code={state.code} displayName={state.name} /> : null}
    </Dialog>
  );
}
