import { useRef, useState, type FormEvent } from 'react';
import { useAuth, useSession } from '../auth/AuthContext';
import { ErrorMessage, LoadError } from '../components/Alert';
import { Badge } from '../components/Badge';
import { Button } from '../components/Button';
import { Card, EmptyState } from '../components/Card';
import { DataTable, type Column } from '../components/DataTable';
import { ConfirmDialog, Dialog } from '../components/Dialog';
import { SelectField, TextField } from '../components/Field';
import { useInvalidFocus } from '../components/Form';
import { PageHeader } from '../components/PageHeader';
import { RelativeTime } from '../components/RelativeTime';
import { Loading } from '../components/Spinner';
import { useToast } from '../components/Toast';
import { InviteResult, SigninCodeDialog } from '../features/codes';
import { api, isApiError } from '../lib/api';
import { describeError, fieldErrors } from '../lib/errors';
import { formatNumber } from '../lib/format';
import { useResource } from '../lib/hooks';
import type { AdminUser, Code, Role } from '../lib/types';
import { checkDisplayName, checkUsername, compact, type Errors } from '../lib/validation';
import { S } from '../strings';
import './pages.css';

const USER_ERRORS = {
  cannot_modify_self: S.users.cannotModifySelf,
  user_limit_reached: S.users.limitReached,
  username_taken: S.users.usernameTaken,
};

function StateBadge({ user }: { user: AdminUser }) {
  if (user.disabled) return <Badge tone="error">{S.users.stateDisabled}</Badge>;
  if (!user.hasPassword) return <Badge tone="warning">{S.users.statePending}</Badge>;
  return (
    <Badge tone="success" dot>
      {S.users.stateActive}
    </Badge>
  );
}

export function UsersPage() {
  const session = useSession();
  const auth = useAuth();
  const toast = useToast();
  const users = useResource((signal) => api.users(signal).then((r) => r.users), []);
  const [creating, setCreating] = useState(false);
  const [inviteFor, setInviteFor] = useState<AdminUser | null>(null);
  const [codeFor, setCodeFor] = useState<AdminUser | null>(null);
  const [disabling, setDisabling] = useState<AdminUser | null>(null);
  const [revoking, setRevoking] = useState<AdminUser | null>(null);
  const [enabling, setEnabling] = useState<string | null>(null);

  const merge = (user: Partial<AdminUser> & { id: string }) =>
    users.setData((list) => list?.map((u) => (u.id === user.id ? { ...u, ...user } : u)));

  const enable = async (user: AdminUser) => {
    setEnabling(user.id);
    try {
      const { user: updated } = await api.updateUser(user.id, { disabled: false });
      merge(updated);
      toast.success(S.users.enabledToast(updated.displayName));
    } catch (e) {
      toast.error(describeError(e, USER_ERRORS));
    } finally {
      setEnabling(null);
    }
  };

  const columns: Column<AdminUser>[] = [
    {
      key: 'user',
      header: S.users.columnUser,
      primary: true,
      render: (user) => (
        <span className="cell-with-icon">
          <span className="cell-icon" aria-hidden="true">
            {[...user.displayName][0]?.toUpperCase()}
          </span>
          <span className="cell-title">
            <span className="cell-title__main">
              {user.displayName}
              {user.id === session.user.id ? <Badge tone="accent">{S.users.you}</Badge> : null}
            </span>
            <span className="cell-title__sub">@{user.username}</span>
          </span>
        </span>
      ),
    },
    {
      key: 'role',
      header: S.users.columnRole,
      render: (user) => (user.role === 'admin' ? S.users.roleAdmin : S.users.roleUser),
    },
    { key: 'state', header: S.users.columnState, render: (user) => <StateBadge user={user} /> },
    {
      key: 'devices',
      header: S.users.columnDevices,
      render: (user) => formatNumber(user.activeDevices),
    },
    { key: 'created', header: S.users.columnCreated, render: (user) => <RelativeTime at={user.createdAt} /> },
    {
      key: 'actions',
      header: S.users.columnActions,
      bareInCards: true,
      align: 'end',
      render: (user) => {
        const self = user.id === session.user.id;
        return (
          <div className="row-actions row-actions--grid">
            <Button
              size="sm"
              icon="key"
              onClick={() => setCodeFor(user)}
              disabled={user.disabled}
              aria-label={`${S.users.signinCode}: ${user.displayName}`}
            >
              {S.users.signinCode}
            </Button>
            <Button
              size="sm"
              icon="link"
              onClick={() => setInviteFor(user)}
              disabled={user.disabled}
              aria-label={`${user.hasPassword ? S.users.resetPassword : S.users.newInvite}: ${user.displayName}`}
            >
              {user.hasPassword ? S.users.resetPassword : S.users.newInvite}
            </Button>
            <Button
              size="sm"
              variant="ghost"
              icon="logout"
              onClick={() => setRevoking(user)}
              disabled={user.activeDevices === 0}
              aria-label={`${S.users.revokeDevices}: ${user.displayName}`}
            >
              {S.users.revokeDevices}
            </Button>
            {self ? null : user.disabled ? (
              <Button
                size="sm"
                variant="ghost"
                icon="power"
                onClick={() => enable(user)}
                loading={enabling === user.id}
                aria-label={`${S.users.enable}: ${user.displayName}`}
              >
                {S.users.enable}
              </Button>
            ) : (
              <Button
                size="sm"
                variant="danger-ghost"
                icon="ban"
                onClick={() => setDisabling(user)}
                aria-label={`${S.users.disable}: ${user.displayName}`}
              >
                {S.users.disable}
              </Button>
            )}
          </div>
        );
      },
    },
  ];

  const list = users.data;
  return (
    <>
      <PageHeader
        title={S.users.title}
        description={S.users.lead}
        actions={
          <Button variant="primary" icon="userPlus" onClick={() => setCreating(true)}>
            {S.users.create}
          </Button>
        }
      />
      {users.error && !list ? <LoadError error={users.error} onRetry={users.reload} /> : null}
      {!list && !users.error ? <Loading label={S.app.loading} /> : null}
      {list ? (
        <Card flush>
          {list.length === 0 ? (
            <EmptyState icon="users" title={S.users.emptyTitle}>
              {S.users.emptyBody}
            </EmptyState>
          ) : (
            <DataTable
              caption={S.users.title}
              columns={columns}
              rows={list}
              rowKey={(u) => u.id}
              rowClassName={(u) => (u.disabled ? 'row--muted' : undefined)}
            />
          )}
        </Card>
      ) : null}

      {creating ? (
        <CreateUserDialog
          onClose={() => setCreating(false)}
          onCreated={() => users.reload()}
        />
      ) : null}
      {inviteFor ? <InviteDialog user={inviteFor} onClose={() => setInviteFor(null)} /> : null}
      {codeFor ? (
        <SigninCodeDialog
          target={{ kind: 'user', id: codeFor.id, displayName: codeFor.displayName }}
          onClose={() => setCodeFor(null)}
        />
      ) : null}
      <ConfirmDialog
        open={disabling !== null}
        title={disabling ? S.users.disableTitle(disabling.displayName) : ''}
        body={S.users.disableBody}
        confirmLabel={S.users.disableConfirm}
        errorOverrides={USER_ERRORS}
        onClose={() => setDisabling(null)}
        onConfirm={async () => {
          if (!disabling) return;
          const { user } = await api.updateUser(disabling.id, { disabled: true });
          merge({ ...user, activeDevices: 0 });
          toast.success(S.users.disabledToast(user.displayName));
          setDisabling(null);
        }}
      />
      <ConfirmDialog
        open={revoking !== null}
        title={revoking ? S.users.revokeTitle(revoking.displayName) : ''}
        body={
          revoking?.id === session.user.id ? (
            <>
              <p>{S.users.revokeBody}</p>
              <p>{S.users.revokeSelfBody}</p>
            </>
          ) : (
            S.users.revokeBody
          )
        }
        confirmLabel={S.users.revokeConfirm}
        onClose={() => setRevoking(null)}
        onConfirm={async () => {
          if (!revoking) return;
          const { revoked } = await api.revokeUserDevices(revoking.id);
          toast.success(S.users.revoked(revoked));
          if (revoking.id === session.user.id) {
            auth.sessionEnded();
            return;
          }
          merge({ id: revoking.id, activeDevices: 0 });
          setRevoking(null);
        }}
      />
    </>
  );
}

function CreateUserDialog({ onClose, onCreated }: { onClose: () => void; onCreated: () => void }) {
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [role, setRole] = useState<Role>('user');
  const [errors, setErrors] = useState<Errors>({});
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState<{ invite: Code; displayName: string } | null>(null);
  const formRef = useRef<HTMLFormElement>(null);
  const focusInvalid = useInvalidFocus(formRef);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (busy) return;
    const name = username.trim().toLowerCase();
    const shownName = displayName.trim();
    const found = compact({ username: checkUsername(name), displayName: checkDisplayName(shownName) });
    setErrors(found);
    setError(null);
    if (Object.keys(found).length > 0) {
      focusInvalid();
      return;
    }
    setBusy(true);
    try {
      const { user, invite } = await api.createUser({ username: name, displayName: shownName, role });
      setResult({ invite, displayName: user.displayName });
      onCreated();
    } catch (e) {
      if (isApiError(e, 'username_taken')) {
        setErrors({ username: S.users.usernameTaken });
        focusInvalid();
      } else {
        const mapped = fieldErrors(e);
        setErrors(mapped);
        if (Object.keys(mapped).length > 0) focusInvalid();
        setError({ value: e, id: Date.now() });
      }
    } finally {
      setBusy(false);
    }
  };

  if (result) {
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
        <InviteResult invite={result.invite} displayName={result.displayName} />
      </Dialog>
    );
  }

  return (
    <Dialog
      key="form"
      open
      onClose={onClose}
      title={S.users.createTitle}
      description={S.users.createLead}
      size="md"
      dismissible={!busy}
      footer={
        <>
          <Button variant="secondary" onClick={onClose} disabled={busy}>
            {S.common.cancel}
          </Button>
          <Button type="submit" form="create-user" variant="primary" icon="userPlus" loading={busy} loadingLabel={S.users.creating}>
            {S.users.create}
          </Button>
        </>
      }
    >
      <form id="create-user" ref={formRef} className="form" onSubmit={submit} noValidate>
        {error ? <ErrorMessage key={error.id} error={error.value} overrides={USER_ERRORS} /> : null}
        <TextField
          label={S.users.username}
          hint={S.users.usernameHint}
          value={username}
          onChange={setUsername}
          error={errors.username}
          autoComplete="off"
          autoCapitalize="none"
          autoCorrect="off"
          spellCheck={false}
        />
        <TextField
          label={S.users.displayName}
          value={displayName}
          onChange={setDisplayName}
          error={errors.displayName}
          autoComplete="off"
        />
        <SelectField
          label={S.users.role}
          hint={S.users.roleHint}
          value={role}
          onChange={(value) => setRole(value === 'admin' ? 'admin' : 'user')}
          error={errors.role}
          options={[
            { value: 'user', label: S.users.roleUser },
            { value: 'admin', label: S.users.roleAdmin },
          ]}
        />
      </form>
    </Dialog>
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
