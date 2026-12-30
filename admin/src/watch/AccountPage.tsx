import { useState } from 'react';
import { useAuth, useSession } from '../auth/AuthContext';
import { LoadError } from '../components/Alert';
import { Button } from '../components/Button';
import { ConfirmDialog } from '../components/Dialog';
import { Icon, type IconName } from '../components/Icon';
import { Loading } from '../components/Spinner';
import { useToast } from '../components/Toast';
import { api } from '../lib/api';
import { formatRelative } from '../lib/format';
import { useNow, useResource } from '../lib/hooks';
import { Link } from '../lib/router';
import type { Device, Platform } from '../lib/types';
import { ChangePasswordForm } from '../pages/SettingsPage';
import { S } from '../strings';
import { Seat } from './Seats';
import { WatchTitle } from './WatchShell';

const T = S.watch;

const DEVICE_ICON: Record<Platform, IconName> = { 'android-tv': 'tv', 'android-phone': 'phone', web: 'globe' };

export function AccountPage() {
  const { user } = useSession();
  const auth = useAuth();
  const toast = useToast();
  const now = useNow();
  const devices = useResource((signal) => api.myDevices(signal).then((r) => r.devices.filter((d) => d.revokedAt === null)), []);
  const [ending, setEnding] = useState<Device | null>(null);
  const [signingOut, setSigningOut] = useState(false);

  return (
    <>
      <WatchTitle title={T.account} />
      <div className="watch-row watch-row--me">
        <Seat kind="me" name={user.displayName} size={44} />
        <span className="watch-row__text">
          <span className="watch-row__title">{user.displayName}</span>
          <span className="watch-row__line">{T.usernameLine(user.username)}</span>
        </span>
      </div>
      <ul className="watch-list watch-list--links">
        <LinkRow to="/watch/sources" icon="sources" title={T.mySources} line={T.mySourcesBody} />
        <LinkRow to="/watch/password" icon="key" title={S.settings.changePassword} />
        {user.role === 'admin' ? <LinkRow to="/" icon="settings" title={T.adminPanel} line={T.adminPanelBody} /> : null}
      </ul>
      <section className="watch-section" aria-labelledby="sessions">
        <h2 id="sessions">{T.sessions}</h2>
        {!devices.data ? (
          devices.error ? (
            <LoadError error={devices.error} onRetry={devices.reload} />
          ) : (
            <Loading label={S.app.loading} />
          )
        ) : (
          <ul className="watch-list">
            {devices.data.map((device) => (
              <li key={device.id} className="watch-row">
                <span className="watch-row__icon">
                  <Icon name={DEVICE_ICON[device.platform]} size={20} />
                </span>
                <span className="watch-row__text">
                  <span className="watch-row__title">{device.name}</span>
                  <span className="watch-row__line">
                    {device.current ? T.thisDevice : T.lastUsed(formatRelative(device.lastSeenAt ?? device.createdAt, now))}
                  </span>
                </span>
                {device.current ? null : (
                  <button
                    type="button"
                    className="text-button text-button--danger"
                    aria-label={`${T.endSession}: ${device.name}`}
                    onClick={() => setEnding(device)}
                  >
                    {T.endSession}
                  </button>
                )}
              </li>
            ))}
          </ul>
        )}
      </section>
      <Button
        block
        icon="logout"
        loading={signingOut}
        loadingLabel={S.nav.signingOut}
        onClick={async () => {
          setSigningOut(true);
          await auth.signOut();
        }}
      >
        {S.settings.signOut}
      </Button>
      <ConfirmDialog
        open={ending !== null}
        title={ending ? T.endSessionTitle(ending.name) : ''}
        body={T.endSessionBody}
        confirmLabel={T.endSessionConfirm}
        onClose={() => setEnding(null)}
        onConfirm={async () => {
          if (!ending) return;
          await api.revokeMyDevice(ending.id);
          setEnding(null);
          toast.success(T.sessionEnded(ending.name));
          devices.reload();
        }}
      />
    </>
  );
}

function LinkRow({ to, icon, title, line }: { to: string; icon: IconName; title: string; line?: string }) {
  return (
    <li>
      <Link to={to} className="watch-row">
        <span className="watch-row__icon">
          <Icon name={icon} size={20} />
        </span>
        <span className="watch-row__text">
          <span className="watch-row__title">{title}</span>
          {line ? <span className="watch-row__line">{line}</span> : null}
        </span>
        <Icon name="chevronRight" size={22} />
      </Link>
    </li>
  );
}

export function PasswordPage() {
  return (
    <>
      <WatchTitle title={S.settings.changePassword} back="/watch/account" />
      <p className="watch-lead">{S.settings.changePasswordLead}</p>
      <ChangePasswordForm />
    </>
  );
}
