import { useState } from 'react';
import { useSession } from '../auth/AuthContext';
import { ErrorMessage, LoadError } from '../components/Alert';
import { Button, ButtonLink } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { Icon } from '../components/Icon';
import { Loading } from '../components/Spinner';
import { api, isApiError } from '../lib/api';
import { formatTime, initial } from '../lib/format';
import { Link, navigate } from '../lib/router';
import type { Room, RoomInvite } from '../lib/types';
import { S } from '../strings';
import { NotUpToDate, useWatchData } from './data';
import { Seat, SeatRow } from './Seats';
import { WatchTitle } from './WatchShell';

const T = S.watch;

export const roomPath = (id: string): string => `/watch/room/${encodeURIComponent(id)}`;

export function RoomsPage() {
  const { rooms, friends, reload } = useWatchData();
  const { user } = useSession();
  const [invite, setInvite] = useState<RoomInvite | null>(null);
  const { data } = rooms;
  const title = (
    <WatchTitle
      title={T.name}
      action={
        <button type="button" className="watch-icon-button" aria-label={T.refresh} onClick={reload}>
          <Icon name="refresh" size={22} />
        </button>
      }
    />
  );

  if (!data) {
    return (
      <>
        {title}
        {rooms.error ? <LoadError error={rooms.error} onRetry={reload} /> : <Loading label={S.app.loading} />}
      </>
    );
  }
  const alone = !data.room && data.invites.length === 0 && friends.data?.friends.length === 0;
  if (alone) {
    return (
      <>
        {title}
        <NotUpToDate of={rooms} onRetry={reload} />
        <div className="watch-empty">
          <span className="seats seats--large" aria-hidden="true">
            <Seat kind="me" name={user.displayName} size={48} />
            <Seat kind="free" size={48} />
            <Seat kind="free" size={48} />
            <Seat kind="free" size={48} />
          </span>
          <h2>{T.emptyTitle}</h2>
          <p>{T.emptyBody}</p>
          <ButtonLink to="/watch/friends?ekle=1" variant="primary" icon="plus" block>
            {T.addFriend}
          </ButtonLink>
          <ButtonLink to="/watch/new" block>
            {T.createRoom}
          </ButtonLink>
        </div>
      </>
    );
  }
  return (
    <>
      {title}
      <NotUpToDate of={rooms} onRetry={reload} />
      <section className="watch-section" aria-labelledby="my-rooms">
        <h2 id="my-rooms">{T.rooms}</h2>
        {data.room ? (
          <RoomCard room={data.room} you={user.id} />
        ) : (
          <Link to="/watch/new" className="new-room">
            <span className="new-room__text">
              <span className="watch-row__title">{T.createRoom}</span>
              <span className="watch-row__line">{T.createRoomBody}</span>
            </span>
            <Icon name="plus" size={24} />
          </Link>
        )}
      </section>
      {data.invites.length > 0 ? (
        <section className="watch-section" aria-labelledby="my-invites">
          <h2 id="my-invites">{T.invites}</h2>
          <ul className="watch-list">
            {data.invites.map((item) => (
              <li key={item.roomId}>
                <button type="button" className="ticket" onClick={() => setInvite(item)}>
                  <span className="ticket__body">
                    <Seat kind="taken" name={item.from.name} size={34} />
                    <span className="watch-row__text">
                      <span className="watch-row__title">{item.from.name}</span>
                      <span className="watch-row__line">{T.invitedYou}</span>
                    </span>
                  </span>
                  <span className="ticket__stub">
                    <Icon name="chevronRight" size={22} />
                  </span>
                </button>
              </li>
            ))}
          </ul>
        </section>
      ) : null}
      {invite ? <InviteDialog invite={invite} room={data.room} onClose={() => setInvite(null)} onAnswered={reload} /> : null}
    </>
  );
}

function RoomCard({ room, you }: { room: Room; you: string }) {
  const owner = room.members.find((m) => m.userId === room.ownerId);
  const closes = formatTime(room.expiresAt);
  return (
    <Link to={roomPath(room.id)} className="room-card" aria-label={T.openRoom(room.name)}>
      <span className="room-card__head">
        <span className="room-card__name">{room.name}</span>
        <Icon name="chevronRight" size={22} />
      </span>
      <span className="room-card__now">
        <ChannelTile name={room.channel?.name} size="sm" />
        <span className="watch-row__text">
          <span className="watch-row__title">{room.channel?.name ?? T.noChannel}</span>
          <span className="watch-row__line">
            {room.ownerId === you || !owner ? T.closesAt(closes) : T.ownersRoom(owner.name, closes)}
          </span>
        </span>
      </span>
      <SeatRow room={room} you={you} />
    </Link>
  );
}

/** The channel's square: its first letter, as in the app's own list. */
export function ChannelTile({ name, size }: { name?: string; size?: 'sm' }) {
  return (
    <span className={`channel-tile${size ? ` channel-tile--${size}` : ''}`} aria-hidden="true">
      {name ? initial(name) : <Icon name="tv" size={size ? 18 : 26} />}
    </span>
  );
}

function InviteDialog({
  invite,
  room,
  onClose,
  onAnswered,
}: {
  invite: RoomInvite;
  room: Room | null;
  onClose: () => void;
  onAnswered: () => void;
}) {
  const { user } = useSession();
  const [busy, setBusy] = useState<'join' | 'decline' | null>(null);
  const [error, setError] = useState<unknown>(null);

  const answer = async (kind: 'join' | 'decline') => {
    setBusy(kind);
    setError(null);
    try {
      if (kind === 'join') {
        await api.joinRoom(invite.roomId);
        navigate(roomPath(invite.roomId));
        return;
      }
      await api.deleteInvite(invite.roomId, user.id);
      onAnswered();
      onClose();
    } catch (e) {
      setError(e);
      setBusy(null);
      if (isApiError(e) && (e.status === 404 || e.code === 'room_closed')) onAnswered();
    }
  };

  return (
    <Dialog
      open
      onClose={onClose}
      title={T.inviteTitle(invite.from.name)}
      description={room ? T.inviteBusyBody(room.name) : T.inviteBody}
      dismissible={busy === null}
      footer={
        <>
          <Button onClick={() => answer('decline')} loading={busy === 'decline'} disabled={busy !== null}>
            {T.decline}
          </Button>
          {room ? (
            <ButtonLink to={roomPath(room.id)} variant="primary">
              {T.goToMyRoom}
            </ButtonLink>
          ) : (
            <Button variant="primary" onClick={() => answer('join')} loading={busy === 'join'} loadingLabel={T.joining} disabled={busy !== null}>
              {T.join}
            </Button>
          )}
        </>
      }
    >
      {error ? <ErrorMessage error={error} overrides={{ not_found: T.inviteGone, room_closed: T.inviteGone }} /> : null}
    </Dialog>
  );
}
