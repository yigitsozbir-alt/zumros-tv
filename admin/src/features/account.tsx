import type { ReactNode } from 'react';
import { Alert, LoadError } from '../components/Alert';
import { ButtonLink } from '../components/Button';
import { Card, EmptyState } from '../components/Card';
import { PageHeader } from '../components/PageHeader';
import { Loading } from '../components/Spinner';
import { api } from '../lib/api';
import { useResource } from '../lib/hooks';
import { OpenedAccount } from '../lib/source-scope';
import type { AdminUser } from '../lib/types';
import { S } from '../strings';

/**
 * One account, opened by the administrator. Whatever the pages inside read or change, the server
 * writes down first (docs/security.md §6); this says so where it happens.
 */
export function OpenAccount({
  id,
  children,
}: {
  id: string;
  children: (user: AdminUser, change: (part: Partial<AdminUser>) => void) => ReactNode;
}) {
  const users = useResource((signal) => api.users(signal).then((r) => r.users), []);
  const user = users.data?.find((u) => u.id === id);
  if (user) {
    const change = (part: Partial<AdminUser>) =>
      users.setData((list) => list?.map((u) => (u.id === id ? { ...u, ...part } : u)));
    return (
      <OpenedAccount account={user}>
        {children(user, change)}
      </OpenedAccount>
    );
  }
  return (
    <>
      <PageHeader title={S.account.title} back={{ to: '/users', label: S.users.title }} />
      {users.error ? <LoadError error={users.error} onRetry={users.reload} /> : null}
      {users.loading ? <Loading label={S.app.loading} /> : null}
      {users.data && !users.loading ? (
        <Card>
          <EmptyState
            icon="users"
            title={S.account.missing}
            action={
              <ButtonLink to="/users" variant="primary">
                {S.users.title}
              </ButtonLink>
            }
          />
        </Card>
      ) : null}
    </>
  );
}

/** Shown on every page of an opened account. */
export function RecordedNote({ name }: { name: string }) {
  return (
    <Alert tone="info" icon="audit">
      {S.account.recorded(name)}
    </Alert>
  );
}
