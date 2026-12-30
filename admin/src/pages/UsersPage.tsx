import { useRef, useState, type FormEvent } from 'react';
import { useSession } from '../auth/AuthContext';
import { ErrorMessage, LoadError } from '../components/Alert';
import { Badge } from '../components/Badge';
import { Button, ButtonLink } from '../components/Button';
import { Card, EmptyState } from '../components/Card';
import { DataTable, type Column } from '../components/DataTable';
import { Dialog } from '../components/Dialog';
import { SelectField, TextField } from '../components/Field';
import { useInvalidFocus } from '../components/Form';
import { PageHeader } from '../components/PageHeader';
import { RelativeTime } from '../components/RelativeTime';
import { Loading } from '../components/Spinner';
import { InviteResult } from '../features/codes';
import { StateBadge, USER_ERRORS, UserActions } from '../features/users';
import { api, isApiError } from '../lib/api';
import { fieldErrors } from '../lib/errors';
import { formatNumber, initial } from '../lib/format';
import { useResource } from '../lib/hooks';
import type { AdminUser, Code, Role } from '../lib/types';
import { checkDisplayName, checkUsername, compact, type Errors } from '../lib/validation';
import { S } from '../strings';
import './pages.css';

export function UsersPage() {
  const session = useSession();
  const users = useResource((signal) => api.users(signal).then((r) => r.users), []);
  const [creating, setCreating] = useState(false);

  const change = (id: string, part: Partial<AdminUser>) =>
    users.setData((list) => list?.map((u) => (u.id === id ? { ...u, ...part } : u)));

  const columns: Column<AdminUser>[] = [
    {
      key: 'user',
      header: S.users.columnUser,
      primary: true,
      render: (user) => (
        <span className="cell-with-icon">
          <span className="cell-icon" aria-hidden="true">
            {initial(user.displayName)}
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
      render: (user) => (
        <div className="row-actions row-actions--grid">
          {user.id === session.user.id ? null : (
            <ButtonLink
              to={`/users/${encodeURIComponent(user.id)}`}
              size="sm"
              variant="primary"
              icon="person"
              className="row-actions__open"
              aria-label={`${S.account.open}: ${user.displayName}`}
            >
              {S.account.open}
            </ButtonLink>
          )}
          <UserActions user={user} onChange={(part) => change(user.id, part)} />
        </div>
      ),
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
