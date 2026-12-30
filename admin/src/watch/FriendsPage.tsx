import { useEffect, useState, type FormEvent, type ReactNode } from 'react';
import { useSession } from '../auth/AuthContext';
import { ErrorMessage, LoadError } from '../components/Alert';
import { Button, ButtonLink } from '../components/Button';
import { CodeReveal } from '../components/CodeReveal';
import { ConfirmDialog, Dialog } from '../components/Dialog';
import { TextField } from '../components/Field';
import { Icon } from '../components/Icon';
import { Segmented } from '../components/Segmented';
import { Loading } from '../components/Spinner';
import { useToast } from '../components/Toast';
import { api } from '../lib/api';
import { formatCode, isValidCode, normalizeCode } from '../lib/codes';
import { describeError } from '../lib/errors';
import { formatDateTime } from '../lib/format';
import { navigate, useLocation } from '../lib/router';
import type { Code, Person, Room } from '../lib/types';
import { LANGUAGE, S } from '../strings';
import { NotUpToDate, useWatchData } from './data';
import { Seat } from './Seats';
import { WatchTitle } from './WatchShell';

const T = S.watch;
const DAY = 24 * 60 * 60 * 1000;
/** A request the server keeps this long. */
const REQUEST_MS = 14 * DAY;
const dayFormat = new Intl.DateTimeFormat(LANGUAGE, { day: 'numeric', month: 'long', timeZone: 'Europe/Istanbul' });

const daysLeft = (at: number): number => Math.max(1, Math.ceil((at + REQUEST_MS - Date.now()) / DAY));

export function FriendsPage() {
  const { friends, rooms, reload } = useWatchData();
  const { user } = useSession();
  const { query } = useLocation();
  const [adding, setAdding] = useState(false);
  const [friend, setFriend] = useState<(Person & { since: number }) | null>(null);
  const wantsAdd = query.get('ekle') === '1';
  useEffect(() => {
    if (!wantsAdd) return;
    setAdding(true);
    navigate('/watch/friends', { replace: true });
  }, [wantsAdd]);

  const room = rooms.data?.room ?? null;
  const own = room?.ownerId === user.id ? room : null;
  const { data } = friends;
  return (
    <>
      <WatchTitle
        title={T.friends}
        action={
          <Button icon="plus" onClick={() => setAdding(true)}>
            {T.add}
          </Button>
        }
      />
      {!data ? friends.error ? <LoadError error={friends.error} onRetry={reload} /> : <Loading label={S.app.loading} /> : null}
      <NotUpToDate of={friends} onRetry={reload} />
      {data && data.incoming.length > 0 ? (
        <section className="watch-section" aria-labelledby="incoming">
          <h2 id="incoming">{T.incoming}</h2>
          <ul className="watch-list">
            {data.incoming.map((p) => (
              <Request key={p.userId} person={p} line={T.answerWithin(daysLeft(p.at))} onDone={reload} />
            ))}
          </ul>
        </section>
      ) : null}
      {data ? (
        <section className="watch-section" aria-labelledby="friends">
          <h2 id="friends">{T.yourFriends}</h2>
          {data.friends.length === 0 ? <p className="watch-note">{T.noFriends}</p> : null}
          <ul className="watch-list">
            {data.friends.map((p) => (
              <li key={p.userId}>
                <button type="button" className="watch-row" onClick={() => setFriend(p)}>
                  <Seat kind="taken" name={p.name} size={38} />
                  <span className="watch-row__text">
                    <span className="watch-row__title">{p.name}</span>
                    <span className="watch-row__line">{relation(p, own) ?? T.friendsSince(dayFormat.format(p.since))}</span>
                  </span>
                  <Icon name="chevronRight" size={22} />
                </button>
              </li>
            ))}
          </ul>
        </section>
      ) : null}
      {data && data.outgoing.length > 0 ? (
        <section className="watch-section" aria-labelledby="outgoing">
          <h2 id="outgoing">{T.outgoing}</h2>
          <ul className="watch-list">
            {data.outgoing.map((p) => (
              <PersonRow key={p.userId} name={p.name} line={T.waitsFor(daysLeft(p.at))} waiting>
                <ActionButton onAction={() => api.removeFriend(p.userId).then(reload)}>{T.takeBack}</ActionButton>
              </PersonRow>
            ))}
          </ul>
        </section>
      ) : null}
      {adding ? <AddFriend codeExpiresAt={data?.codeExpiresAt ?? null} onChange={reload} onClose={() => setAdding(false)} /> : null}
      {friend ? (
        <FriendDialog friend={friend} room={room} own={own} onChange={reload} onClose={() => setFriend(null)} />
      ) : null}
    </>
  );
}

function relation(person: Person, own: Room | null): string | null {
  if (own?.members.some((m) => m.userId === person.userId)) return T.inYourRoom;
  if (own?.invited?.some((p) => p.userId === person.userId)) return T.inviteWaiting;
  return null;
}

export function PersonRow({
  name,
  title = name,
  line,
  kind,
  waiting,
  children,
}: {
  /** The seat shows its first letter. */
  name: string;
  title?: string;
  line: string;
  kind?: 'me' | 'taken' | 'invited';
  waiting?: boolean;
  children?: ReactNode;
}) {
  return (
    <li className="watch-row">
      <Seat kind={kind ?? (waiting ? 'invited' : 'taken')} name={name} size={38} />
      <span className="watch-row__text">
        <span className="watch-row__title">{title}</span>
        <span className="watch-row__line">{line}</span>
      </span>
      {children}
    </li>
  );
}

/** A small action in a row; a failure is told in a notice. */
export function ActionButton({
  onAction,
  tone = 'plain',
  children,
  label,
}: {
  onAction: () => Promise<unknown>;
  tone?: 'plain' | 'danger' | 'primary';
  children: string;
  label?: string;
}) {
  const toast = useToast();
  const [busy, setBusy] = useState(false);
  return (
    <button
      type="button"
      className={`text-button text-button--${tone}`}
      disabled={busy}
      aria-label={label}
      onClick={async () => {
        setBusy(true);
        try {
          await onAction();
        } catch (error) {
          toast.error(describeError(error));
        } finally {
          setBusy(false);
        }
      }}
    >
      {children}
    </button>
  );
}

function Request({ person, line, onDone }: { person: Person; line: string; onDone: () => void }) {
  const toast = useToast();
  const [busy, setBusy] = useState<'accept' | 'refuse' | null>(null);
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const answer = async (kind: 'accept' | 'refuse') => {
    setBusy(kind);
    setError(null);
    try {
      if (kind === 'accept') {
        await api.acceptFriend(person.userId);
        toast.success(T.nowFriends(person.name));
      } else {
        await api.declineFriend(person.userId);
        toast.info(T.refused(person.name));
      }
      onDone();
    } catch (e) {
      setError({ value: e, id: Date.now() });
      setBusy(null);
    }
  };
  return (
    <li className="request">
      <span className="request__who">
        <Seat kind="invited" name={person.name} size={38} />
        <span className="watch-row__text">
          <span className="watch-row__title">{person.name}</span>
          <span className="watch-row__line">{line}</span>
        </span>
      </span>
      {error ? <ErrorMessage key={error.id} error={error.value} /> : null}
      <span className="request__answers">
        <Button variant="primary" loading={busy === 'accept'} disabled={busy !== null} onClick={() => answer('accept')}>
          {T.accept}
        </Button>
        <Button loading={busy === 'refuse'} disabled={busy !== null} onClick={() => answer('refuse')}>
          {T.refuse}
        </Button>
      </span>
    </li>
  );
}

function FriendDialog({
  friend,
  room,
  own,
  onChange,
  onClose,
}: {
  friend: Person & { since: number };
  room: Room | null;
  own: Room | null;
  onChange: () => void;
  onClose: () => void;
}) {
  const toast = useToast();
  const [removing, setRemoving] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const status = relation(friend, own);

  if (removing) {
    return (
      <ConfirmDialog
        open
        title={T.unfriendTitle(friend.name)}
        body={T.unfriendBody}
        confirmLabel={T.unfriend}
        onClose={onClose}
        onConfirm={async () => {
          await api.removeFriend(friend.userId);
          onChange();
          onClose();
        }}
      />
    );
  }
  return (
    <Dialog open onClose={onClose} title={friend.name} description={status ?? T.friendsSince(dayFormat.format(friend.since))}>
      {error ? <ErrorMessage key={error.id} error={error.value} /> : null}
      {own && !status ? (
        <Button
          variant="primary"
          icon="seat"
          block
          loading={busy}
          onClick={async () => {
            setBusy(true);
            setError(null);
            try {
              await api.invite(own.id, friend.userId);
              toast.success(T.invited(friend.name));
              onChange();
              onClose();
            } catch (e) {
              setError({ value: e, id: Date.now() });
              setBusy(false);
            }
          }}
        >
          {T.inviteToRoom}
        </Button>
      ) : null}
      {!room ? (
        <ButtonLink to={`/watch/new?kim=${encodeURIComponent(friend.userId)}`} variant="primary" icon="seat" block>
          {T.createAndInvite}
        </ButtonLink>
      ) : null}
      <Button variant="danger-ghost" block onClick={() => setRemoving(true)}>
        {T.unfriend}
      </Button>
    </Dialog>
  );
}

function AddFriend({
  codeExpiresAt,
  onChange,
  onClose,
}: {
  codeExpiresAt: number | null;
  onChange: () => void;
  onClose: () => void;
}) {
  const [way, setWay] = useState<'mine' | 'enter'>('mine');
  return (
    <Dialog open onClose={onClose} title={T.addFriend}>
      <Segmented
        label={T.codeChoice}
        value={way}
        onChange={setWay}
        options={[
          { value: 'mine', label: T.myCode },
          { value: 'enter', label: T.enterCode },
        ]}
      />
      {way === 'mine' ? <MyCode expiresAt={codeExpiresAt} onChange={onChange} /> : <EnterCode onDone={onChange} onClose={onClose} />}
    </Dialog>
  );
}

function MyCode({ expiresAt, onChange }: { expiresAt: number | null; onChange: () => void }) {
  const toast = useToast();
  const [code, setCode] = useState<Code | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const run = async (action: () => Promise<void>) => {
    setBusy(true);
    setError(null);
    try {
      await action();
      onChange();
    } catch (e) {
      setError({ value: e, id: Date.now() });
    } finally {
      setBusy(false);
    }
  };
  const has = code !== null || expiresAt !== null;
  return (
    <>
      {code ? (
        <>
          <CodeReveal code={code.code} label={T.codeLabel} />
          <p className="watch-note">
            {T.codeValid(formatDateTime(code.expiresAt))}. {T.codeOnce}
          </p>
          {'share' in navigator ? (
            <Button
              variant="primary"
              icon="share"
              block
              onClick={() => {
                // Closing the phone's own share sheet is not an error.
                navigator.share({ text: T.shareText(formatCode(code.code)) }).catch(() => undefined);
              }}
            >
              {T.share}
            </Button>
          ) : null}
        </>
      ) : (
        <p className="watch-note">{expiresAt === null ? T.noCode : T.hiddenCode(formatDateTime(expiresAt))}</p>
      )}
      {error ? <ErrorMessage key={error.id} error={error.value} /> : null}
      <Button variant={has ? 'secondary' : 'primary'} block loading={busy} onClick={() => run(async () => setCode(await api.createFriendCode()))}>
        {has ? T.newCode : T.makeCode}
      </Button>
      {has ? (
        <Button
          variant="danger-ghost"
          block
          disabled={busy}
          onClick={() =>
            run(async () => {
              await api.deleteFriendCode();
              setCode(null);
              toast.info(T.codeDeleted);
            })
          }
        >
          {T.deleteCode}
        </Button>
      ) : null}
    </>
  );
}

function EnterCode({ onDone, onClose }: { onDone: () => void; onClose: () => void }) {
  const toast = useToast();
  const [value, setValue] = useState('');
  const [invalid, setInvalid] = useState<string | null>(null);
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [busy, setBusy] = useState(false);
  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (busy) return;
    setError(null);
    const valid = isValidCode(value);
    setInvalid(valid ? null : S.validation.code);
    if (!valid) return;
    setBusy(true);
    try {
      const { status, friend } = await api.askFriend(normalizeCode(value));
      toast.success(status === 'accepted' ? T.nowFriends(friend.name) : T.requestSent(friend.name));
      onDone();
      onClose();
    } catch (e) {
      setError({ value: e, id: Date.now() });
      setBusy(false);
    }
  };
  return (
    <form className="watch-form" onSubmit={submit} noValidate>
      <TextField
        label={T.friendCode}
        hint={T.friendCodeHint}
        value={value}
        onChange={(v) => setValue(v.toUpperCase())}
        error={invalid}
        mono
        autoComplete="off"
        autoCapitalize="characters"
        autoCorrect="off"
        spellCheck={false}
        maxLength={12}
        name="friend-code"
        enterKeyHint="send"
      />
      {error ? <ErrorMessage key={error.id} error={error.value} /> : null}
      <Button type="submit" variant="primary" block loading={busy} loadingLabel={T.sendingRequest}>
        {T.sendRequest}
      </Button>
    </form>
  );
}
