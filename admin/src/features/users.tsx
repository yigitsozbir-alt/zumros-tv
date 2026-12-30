import { useRef, useState } from 'react';
import { useAuth, useSession } from '../auth/AuthContext';
import { ErrorMessage } from '../components/Alert';
import { Badge } from '../components/Badge';
import { Button } from '../components/Button';
import { ConfirmDialog, Dialog } from '../components/Dialog';
import { useToast } from '../components/Toast';
import { api } from '../lib/api';
import { describeError } from '../lib/errors';
import type { AdminUser, Code } from '../lib/types';
import { S } from '../strings';
import { InviteResult, SigninCodeDialog } from './codes';

export const USER_ERRORS = {
  cannot_modify_self: S.users.cannotModifySelf,
  user_limit_reached: S.users.limitReached,
  username_taken: S.users.usernameTaken,
};

export function StateBadge({ user }: { user: AdminUser }) {
  if (user.disabled) return <Badge tone="error">{S.users.stateDisabled}</Badge>;
  if (!user.hasPassword) return <Badge tone="warning">{S.users.statePending}</Badge>;
  return (
    <Badge tone="success" dot>
      {S.users.stateActive}
    </Badge>
  );
}

/** What the administrator can do with an account, with the dialogs that ask first. */
export function UserActions({ user, onChange }: { user: AdminUser; onChange: (part: Partial<AdminUser>) => void }) {
  const session = useSession();
  const auth = useAuth();
  const toast = useToast();
  const [open, setOpen] = useState<'code' | 'invite' | 'revoke' | 'disable' | null>(null);
  const [enabling, setEnabling] = useState(false);
  const self = user.id === session.user.id;
  const label = (action: string) => `${action}: ${user.displayName}`;
  const close = () => setOpen(null);

  const enable = async () => {
    setEnabling(true);
    try {
      const { user: updated } = await api.updateUser(user.id, { disabled: false });
      onChange(updated);
      toast.success(S.users.enabledToast(updated.displayName));
    } catch (e) {
      toast.error(describeError(e, USER_ERRORS));
    } finally {
      setEnabling(false);
    }
  };

  const reset = user.hasPassword ? S.users.resetPassword : S.users.newInvite;
  return (
    <>
      <Button size="sm" icon="key" onClick={() => setOpen('code')} disabled={user.disabled} aria-label={label(S.users.signinCode)}>
        {S.users.signinCode}
      </Button>
      <Button size="sm" icon="link" onClick={() => setOpen('invite')} disabled={user.disabled} aria-label={label(reset)}>
        {reset}
      </Button>
      <Button
        size="sm"
        variant="ghost"
        icon="logout"
        onClick={() => setOpen('revoke')}
        disabled={user.activeDevices === 0}
        aria-label={label(S.users.revokeDevices)}
      >
        {S.users.revokeDevices}
      </Button>
      {self ? null : user.disabled ? (
        <Button size="sm" variant="ghost" icon="power" onClick={enable} loading={enabling} aria-label={label(S.users.enable)}>
          {S.users.enable}
        </Button>
      ) : (
        <Button size="sm" variant="danger-ghost" icon="ban" onClick={() => setOpen('disable')} aria-label={label(S.users.disable)}>
          {S.users.disable}
        </Button>
      )}

      {open === 'invite' ? <InviteDialog user={user} onClose={close} /> : null}
      {open === 'code' ? (
        <SigninCodeDialog target={{ kind: 'user', id: user.id, displayName: user.displayName }} onClose={close} />
      ) : null}
      <ConfirmDialog
        open={open === 'disable'}
        title={S.users.disableTitle(user.displayName)}
        body={S.users.disableBody}
        confirmLabel={S.users.disableConfirm}
        errorOverrides={USER_ERRORS}
        onClose={close}
        onConfirm={async () => {
          const { user: updated } = await api.updateUser(user.id, { disabled: true });
          onChange({ ...updated, activeDevices: 0 });
          toast.success(S.users.disabledToast(updated.displayName));
          close();
        }}
      />
      <ConfirmDialog
        open={open === 'revoke'}
        title={S.users.revokeTitle(user.displayName)}
        body={
          self ? (
            <>
              <p>{S.users.revokeBody}</p>
              <p>{S.users.revokeSelfBody}</p>
            </>
          ) : (
            S.users.revokeBody
          )
        }
        confirmLabel={S.users.revokeConfirm}
        onClose={close}
        onConfirm={async () => {
          const { revoked } = await api.revokeUserDevices(user.id);
          toast.success(S.users.revoked(revoked));
          if (self) {
            auth.sessionEnded();
            return;
          }
          onChange({ activeDevices: 0 });
          close();
        }}
      />
    </>
  );
}

function InviteDialog({ user, onClose }: { user: AdminUser; onClose: () => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [invite, setInvite] = useState<Code | null>(null);
  const cancelRef = useRef<HTMLButtonElement>(null);

  const create = async () => {
    setBusy(true);
    setError(null);
    try {
      setInvite((await api.createInvite(user.id)).invite);
    } catch (e) {
      setError({ value: e, id: Date.now() });
    } finally {
      setBusy(false);
    }
  };

  if (invite) {
    return (
      <Dialog
        key="result"
        open
        onClose={onClose}
        title={S.users.inviteTitle}
        size="md"
        footer={
          <Button variant="primary" onClick={onClose}>
            {S.common.done}
          </Button>
        }
      >
        <InviteResult invite={invite} displayName={user.displayName} />
      </Dialog>
    );
  }

  const reset = user.hasPassword;
  return (
    <Dialog
      key="confirm"
      open
      onClose={onClose}
      role="alertdialog"
      title={reset ? S.users.resetTitle(user.displayName) : S.users.newInviteTitle(user.displayName)}
      description={reset ? S.users.resetBody : S.users.newInviteBody}
      initialFocus={cancelRef}
      dismissible={!busy}
      footer={
        <>
          <Button ref={cancelRef} variant="secondary" onClick={onClose} disabled={busy}>
            {S.common.cancel}
          </Button>
          <Button variant="primary" icon="link" onClick={create} loading={busy}>
            {S.users.createInvite}
          </Button>
        </>
      }
    >
      {error ? <ErrorMessage key={error.id} error={error.value} overrides={USER_ERRORS} /> : null}
    </Dialog>
  );
}
