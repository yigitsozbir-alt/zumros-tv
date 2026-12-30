import { useState } from 'react';
import { useSession } from '../auth/AuthContext';
import { LoadError } from '../components/Alert';
import { Badge } from '../components/Badge';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { ConfirmDialog } from '../components/Dialog';
import { SelectField } from '../components/Field';
import { useToast } from '../components/Toast';
import { api } from '../lib/api';
import { useResource } from '../lib/hooks';
import type { AdminUser, SharedSource } from '../lib/types';
import { S } from '../strings';
import './shared-sources.css';

/**
 * The sources added before sources had owners. The administrator hands each one to one
 * account; the server refuses while another account that uses it has no source of its own.
 */
export function SharedSources({ onGiven }: { onGiven: () => void }) {
  const me = useSession().user.id;
  const data = useResource(async (signal) => {
    const [{ sources, owned }, { users }] = await Promise.all([api.sharedSources(signal), api.users(signal)]);
    return { sources, users, ready: new Set(owned.filter((o) => o.enabled > 0).map((o) => o.userId)) };
  }, []);
  if (data.error && !data.data) return <LoadError error={data.error} onRetry={data.reload} />;
  if (!data.data || data.data.sources.length === 0) return null;
  const { sources, users, ready } = data.data;
  return (
    <Card title={S.shared.title} description={S.shared.lead}>
      <ul className="shared-sources">
        {sources.map((source) => (
          <SharedRow
            key={source.id}
            source={source}
            users={users.filter((u) => source.accessUserIds.includes(u.id))}
            // One that nobody uses can only go to the administrator, who once added it.
            owners={users.filter((u) => (source.accessUserIds.length > 0 ? source.accessUserIds.includes(u.id) : u.id === me))}
            ready={ready}
            onGiven={() => {
              data.reload();
              onGiven();
            }}
          />
        ))}
      </ul>
    </Card>
  );
}

function SharedRow({
  source,
  users,
  owners,
  ready,
  onGiven,
}: {
  source: SharedSource;
  users: AdminUser[];
  owners: AdminUser[];
  ready: Set<string>;
  onGiven: () => void;
}) {
  const toast = useToast();
  const [ownerId, setOwnerId] = useState('');
  const [confirming, setConfirming] = useState(false);
  const owner = owners.find((u) => u.id === ownerId);
  return (
    <li className="shared-source">
      <div className="shared-source__who">
        <p className="shared-source__name">{source.name}</p>
        <p className="small muted">{S.shared.users}</p>
        <ul className="cluster">
          {users.length === 0 ? <li className="small muted">{S.shared.nobody}</li> : null}
          {users.map((user) => (
            <li key={user.id}>
              <Badge tone={ready.has(user.id) ? 'success' : 'warning'}>
                {ready.has(user.id) ? user.displayName : `${user.displayName}: ${S.shared.noOwnSource}`}
              </Badge>
            </li>
          ))}
        </ul>
      </div>
      <div className="shared-source__give">
        <SelectField
          label={S.shared.owner}
          value={ownerId}
          onChange={setOwnerId}
          options={[
            { value: '', label: S.shared.choose },
            ...owners.filter((u) => !u.disabled).map((u) => ({ value: u.id, label: u.displayName })),
          ]}
        />
        <Button disabled={!owner} onClick={() => setConfirming(true)}>
          {S.shared.give}
        </Button>
      </div>
      <ConfirmDialog
        open={confirming}
        title={owner ? S.shared.confirmTitle(source.name, owner.displayName) : ''}
        body={S.shared.confirmBody}
        confirmLabel={S.shared.give}
        onClose={() => setConfirming(false)}
        onConfirm={async () => {
          if (!owner) return;
          await api.giveSource(source.id, owner.id);
          setConfirming(false);
          toast.success(S.shared.given(source.name, owner.displayName));
          onGiven();
        }}
      />
    </li>
  );
}
