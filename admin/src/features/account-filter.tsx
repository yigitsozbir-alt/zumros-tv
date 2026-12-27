import { useSession } from '../auth/AuthContext';
import { SelectField } from '../components/Field';
import { api } from '../lib/api';
import { useResource } from '../lib/hooks';
import { navigate, useLocation } from '../lib/router';
import type { AdminUser } from '../lib/types';

/** The account a page is narrowed to, kept in its address (`?userId=`) so it can be linked to. */
export function useAccountFilter(): { userId: string; account: AdminUser | undefined; users: AdminUser[] } {
  const { query } = useLocation();
  const me = useSession().user.id;
  const users = useResource((signal) => api.users(signal).then((r) => r.users.filter((u) => u.id !== me)), []);
  const userId = query.get('userId') ?? '';
  return { userId, account: users.data?.find((u) => u.id === userId), users: users.data ?? [] };
}

export function AccountFilter({ label, all, userId, users }: { label: string; all: string; userId: string; users: AdminUser[] }) {
  const { pathname } = useLocation();
  return (
    <SelectField
      label={label}
      value={userId}
      onChange={(id) => navigate(id ? `${pathname}?userId=${encodeURIComponent(id)}` : pathname, { replace: true })}
      options={[{ value: '', label: all }, ...users.map((u) => ({ value: u.id, label: `${u.displayName} (@${u.username})` }))]}
    />
  );
}
