import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore, type FormEvent, type MouseEvent } from 'react';
import { useSession } from '../auth/AuthContext';
import { ErrorMessage } from '../components/Alert';
import { Button, ButtonLink } from '../components/Button';
import { ConfirmDialog, Dialog } from '../components/Dialog';
import { TextField } from '../components/Field';
import { Icon } from '../components/Icon';
import { Segmented } from '../components/Segmented';
import { Loading } from '../components/Spinner';
import { useToast } from '../components/Toast';
import { api, isApiError } from '../lib/api';
import { formatTime } from '../lib/format';
import { useDocumentTitle } from '../lib/hooks';
import { Link, navigate } from '../lib/router';
import type { ControlMode, Person, Room, RoomMember } from '../lib/types';
import { S } from '../strings';
import { useWatchData } from './data';
import { ActionButton, PersonRow } from './FriendsPage';
import { RoomLive, type Ending, type Line, type ShownReaction } from './live';
import { ChannelTile } from './RoomsPage';
import { SEATS, SeatRow } from './Seats';
import { useVisibleHeight } from './theme';

const T = S.watch;
const REACTIONS = ['👍', '❤️', '😂', '😮', '😢', '👏', '🔥', '⚽'];
const MAX_TEXT = 500;
/** The room's own remaining count is shown for the last characters only. */
const COUNT_FROM = 450;

export function RoomPage({ id }: { id: string }) {
  const live = useMemo(() => new RoomLive(id), [id]);
  useEffect(() => {
    live.start();
    return () => live.stop();
  }, [live]);
  const state = useSyncExternalStore(live.subscribe, live.snapshot, live.snapshot);
  useVisibleHeight();
  useDocumentTitle(T.documentTitle(state.room?.name ?? T.name));
  const { reload, setRoom } = useWatchData();
  const over = state.status === 'ended' && state.ending !== 'replaced';
  useEffect(() => {
    if (over) setRoom(null);
    else if (state.room) setRoom(state.room);
  }, [over, state.room, setRoom]);
  // Whoever comes back to the list finds it looked up anew; an answer from before is dropped.
  useEffect(() => reload, [reload]);

  if (state.status === 'ended' && state.ending) return <Ended ending={state.ending} name={state.room?.name} onAgain={() => live.start()} />;
  if (!state.room || state.you === null) {
    return (
      <div className="room room--waiting">
        <Link to="/watch" className="watch-icon-button" aria-label={T.backToRooms}>
          <Icon name="chevronLeft" size={24} />
        </Link>
        <Loading label={T.connecting} />
      </div>
    );
  }
  return <OpenRoom live={live} room={state.room} you={state.you} state={state} />;
}

function OpenRoom({ live, room, you, state }: { live: RoomLive; room: Room; you: string; state: ReturnType<RoomLive['snapshot']> }) {
  const [sheet, setSheet] = useState<'people' | 'settings' | null>(null);
  const [typing, setTyping] = useState(false);
  const [draft, setDraft] = useState('');
  const owner = room.ownerId === you;
  const invited = useInvited(room, owner);
  const lost = state.status !== 'open';
  const nameOf = useNames(room, you);
  const chosenBy = room.channelBy === you ? T.chosenByYou : room.channelBy ? T.chosenBy(nameOf(room.channelBy)) : null;
  return (
    <div className={`room${typing ? ' room--typing' : ''}`}>
      <header className="room__head">
        <Link to="/watch" className="watch-icon-button" aria-label={T.backToRooms}>
          <Icon name="chevronLeft" size={24} />
        </Link>
        <div className="room__title">
          <h1 id="page-title" tabIndex={-1}>
            {room.name}
          </h1>
          <p>
            <Icon name={lost ? 'unlink' : 'chat'} size={16} />
            {T.people(room.members.length)} · {lost ? T.connecting : T.chatOpen}
          </p>
        </div>
        <button type="button" className="watch-icon-button" aria-label={T.participants} onClick={() => setSheet('people')}>
          <Icon name="users" size={22} />
        </button>
        <button type="button" className="watch-icon-button" aria-label={T.roomSettings} onClick={() => setSheet('settings')}>
          <Icon name="settings" size={22} />
        </button>
      </header>
      {lost ? (
        <div className="room__lost" role="status">
          <span>{T.reconnecting}</span>
          <button type="button" className="text-button text-button--primary" onClick={live.wake}>
            {T.tryNow}
          </button>
        </div>
      ) : null}
      <section className="now-card" aria-label={T.roomNow}>
        <ChannelTile name={room.channel?.name} />
        <div className="now-card__text">
          <p className="now-card__label">{T.roomNow}</p>
          <p className="now-card__name">{room.channel?.name ?? T.noChannel}</p>
          <p className="now-card__line">{room.channel ? chosenBy : T.noChannelBody}</p>
        </div>
      </section>
      <button type="button" className="room__seats" onClick={() => setSheet('people')}>
        <SeatRow room={room} you={you} invited={invited.people} />
        <span className="visually-hidden">{T.participants}</span>
      </button>
      <Chat lines={state.lines} you={you} nameOf={nameOf} live={live} onEdit={setDraft} />
      <Reactions shown={state.reactions} nameOf={nameOf} />
      <div className="room__foot">
        <div className="reactions" role="group" aria-label={T.react('')}>
          {REACTIONS.map((emoji) => (
            <button
              key={emoji}
              type="button"
              className="reactions__key"
              aria-label={T.react(emoji)}
              disabled={lost || state.slow}
              onClick={() => live.react(emoji)}
            >
              {emoji}
            </button>
          ))}
        </div>
        {state.slow ? (
          <p className="room__slow" role="status">
            {T.slowDown}
          </p>
        ) : null}
        <Composer text={draft} setText={setDraft} onSend={(text) => live.say(text)} onTyping={setTyping} />
      </div>
      {sheet === 'people' ? <People room={room} you={you} invited={invited} onClose={() => setSheet(null)} /> : null}
      {sheet === 'settings' ? <RoomSettings room={room} owner={owner} live={live} onClose={() => setSheet(null)} /> : null}
    </div>
  );
}

/** Names by user id; someone who has left keeps the name this page knew. */
function useNames(room: Room, you: string): (userId: string) => string {
  const known = useRef(new Map<string, string>());
  for (const member of room.members) known.current.set(member.userId, member.name);
  return useCallback((userId) => (userId === you ? T.you : (known.current.get(userId) ?? S.common.unknown)), [you]);
}

interface Invited {
  people: Person[];
  reload: () => void;
}

/** Who is still asked: only the owner may know, and only over HTTP. */
function useInvited(room: Room, owner: boolean): Invited {
  const [people, setPeople] = useState<Person[]>([]);
  const [turn, setTurn] = useState(0);
  const seated = room.members.map((m) => m.userId).join();
  useEffect(() => {
    if (!owner) return;
    const controller = new AbortController();
    const load = () => {
      api.room(room.id, controller.signal).then(
        (answer) => setPeople(answer.room.invited ?? []),
        () => undefined, // The seats stay as they were; the live connection says what matters.
      );
    };
    load();
    const onVisible = () => {
      if (document.visibilityState === 'visible') load();
    };
    document.addEventListener('visibilitychange', onVisible);
    return () => {
      controller.abort();
      document.removeEventListener('visibilitychange', onVisible);
    };
  }, [owner, room.id, seated, turn]);
  return { people: owner ? people : [], reload: useCallback(() => setTurn((n) => n + 1), []) };
}

/**
 * Pressing a button here must not take the focus from the message field: its keyboard would
 * close, the page would grow, and the button would have moved from under the finger.
 */
function keepFocus(event: MouseEvent): void {
  if ((event.target as Element).closest('button')) event.preventDefault();
}

function Chat({
  lines,
  you,
  nameOf,
  live,
  onEdit,
}: {
  lines: Line[];
  you: string;
  nameOf: (id: string) => string;
  live: RoomLive;
  onEdit: (text: string) => void;
}) {
  const box = useRef<HTMLDivElement>(null);
  const atEnd = useRef(true);
  const known = useRef(new Set(lines.map((line) => line.clientMsgId)));
  const [unread, setUnread] = useState(0);

  const toEnd = () => {
    const el = box.current;
    if (el) el.scrollTop = el.scrollHeight;
    atEnd.current = true;
    setUnread(0);
  };
  useLayoutEffect(() => {
    // Not by their number: a long talk loses its oldest lines, a refused one goes back to the field.
    const added = lines.filter((line) => !known.current.has(line.clientMsgId));
    known.current = new Set(lines.map((line) => line.clientMsgId));
    const mine = added[added.length - 1]?.userId === you;
    if (atEnd.current || mine) toEnd();
    else if (added.length > 0) setUnread((n) => n + added.length);
  }, [lines, you]);
  useEffect(() => {
    const el = box.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    // The keyboard takes room from the list; the newest message stays in view.
    const observer = new ResizeObserver(() => {
      if (atEnd.current) el.scrollTop = el.scrollHeight;
    });
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  return (
    <div className="chat" onMouseDown={keepFocus}>
      <div
        ref={box}
        className="chat__box"
        role="log"
        aria-label={T.chatLog}
        tabIndex={0}
        onScroll={(event) => {
          const el = event.currentTarget;
          atEnd.current = el.scrollHeight - el.scrollTop - el.clientHeight < 40;
          if (atEnd.current) setUnread(0);
        }}
      >
        <p className="chat__rule">{T.chatRule}</p>
        {lines.length === 0 ? <p className="chat__empty">{T.chatEmpty}</p> : null}
        <ul className="chat__lines">
          {lines.map((line, i) => (
            <Bubble
              key={line.clientMsgId}
              line={line}
              mine={line.userId === you}
              name={lines[i - 1]?.userId === line.userId ? null : nameOf(line.userId)}
              live={live}
              onEdit={onEdit}
            />
          ))}
        </ul>
      </div>
      {unread > 0 ? (
        <button type="button" className="chat__newest" onClick={toEnd}>
          <Icon name="arrowDown" size={16} />
          {T.newMessages(unread)}
        </button>
      ) : null}
    </div>
  );
}

function Bubble({
  line,
  mine,
  name,
  live,
  onEdit,
}: {
  line: Line;
  mine: boolean;
  name: string | null;
  live: RoomLive;
  onEdit: (text: string) => void;
}) {
  const problem = line.state !== 'sent' && line.state !== 'sending';
  return (
    <li className={`bubble${mine ? ' bubble--mine' : ''}${line.state === 'sending' ? ' bubble--sending' : ''}`}>
      <div className="bubble__body">
        {!mine && name ? <span className="bubble__name">{name}</span> : null}
        {mine ? <span className="visually-hidden">{T.you}: </span> : null}
        <span className="bubble__text">{line.text}</span>
        <time className="visually-hidden" dateTime={new Date(line.at).toISOString()}>
          {formatTime(line.at)}
        </time>
      </div>
      {problem ? (
        <span className="bubble__problem">
          {line.state === 'refused' ? T.linkRefused : line.state === 'slow' ? T.slowDown : T.notSent}
          <span className="bubble__actions">
            {line.state === 'refused' ? (
              <button
                type="button"
                className="text-button text-button--primary"
                onClick={() => {
                  onEdit(line.text);
                  live.discard(line.clientMsgId);
                }}
              >
                {S.common.edit}
              </button>
            ) : (
              <button type="button" className="text-button text-button--primary" onClick={() => live.retry(line.clientMsgId)}>
                {S.common.retry}
              </button>
            )}
            <button type="button" className="text-button" onClick={() => live.discard(line.clientMsgId)}>
              {S.common.delete}
            </button>
          </span>
        </span>
      ) : null}
    </li>
  );
}

/** Reactions rise at the right for a moment; the same one from the same person is counted. */
function Reactions({ shown, nameOf }: { shown: ShownReaction[]; nameOf: (id: string) => string }) {
  const groups = new Map<string, ShownReaction & { count: number }>();
  for (const reaction of shown) {
    const key = `${reaction.userId} ${reaction.emoji}`;
    groups.set(key, { ...reaction, count: (groups.get(key)?.count ?? 0) + 1 });
  }
  return (
    <div className="risen" aria-live="polite">
      {[...groups.entries()].map(([key, { userId, emoji, count }]) => (
        <span key={key} className="risen__one">
          <span className="risen__emoji">{emoji}</span>
          {nameOf(userId)}
          {count > 1 ? ` ×${count}` : ''}
        </span>
      ))}
    </div>
  );
}

function Composer({
  text,
  setText,
  onSend,
  onTyping,
}: {
  text: string;
  setText: (text: string) => void;
  onSend: (text: string) => void;
  onTyping: (typing: boolean) => void;
}) {
  const input = useRef<HTMLInputElement>(null);
  const ready = text.trim() !== '';
  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (!ready) return;
    onSend(text.trim());
    setText('');
    input.current?.focus();
  };
  // Only a keyboard on the screen takes room away; a real one doesn't.
  const typing = (on: boolean) => onTyping(on && window.matchMedia('(pointer: coarse)').matches);
  return (
    <form className="composer" onSubmit={submit}>
      <input
        ref={input}
        className="composer__field"
        value={text}
        onChange={(event) => setText(event.target.value)}
        onFocus={() => typing(true)}
        onBlur={() => typing(false)}
        placeholder={T.message}
        aria-label={T.message}
        maxLength={MAX_TEXT}
        enterKeyHint="send"
        autoComplete="off"
        name="message"
      />
      {text.length >= COUNT_FROM ? <span className="composer__left">{T.left(MAX_TEXT - text.length)}</span> : null}
      <button
        type="submit"
        className="composer__send"
        aria-label={T.sendMessage}
        disabled={!ready}
        // The field keeps the focus, so the keyboard stays and nothing moves under the finger.
        onPointerDown={(event) => event.preventDefault()}
      >
        <Icon name="send" size={20} />
      </button>
    </form>
  );
}

function People({ room, you, invited, onClose }: { room: Room; you: string; invited: Invited; onClose: () => void }) {
  const toast = useToast();
  const { friends } = useWatchData();
  const [inviting, setInviting] = useState(false);
  const [removing, setRemoving] = useState<RoomMember | null>(null);
  const owner = room.ownerId === you;
  const free = Math.max(0, SEATS - room.members.length - invited.people.length);
  const inside = new Set([...room.members, ...invited.people].map((p) => p.userId));
  const others = (friends.data?.friends ?? []).filter((f) => !inside.has(f.userId));

  if (removing) {
    return (
      <ConfirmDialog
        open
        title={T.removeTitle(removing.name)}
        body={T.removeBody}
        confirmLabel={T.remove}
        onClose={() => setRemoving(null)}
        onConfirm={async () => {
          await api.removeMember(room.id, removing.userId);
          setRemoving(null);
        }}
      />
    );
  }
  if (inviting) {
    return (
      <Dialog key="invite" open onClose={() => setInviting(false)} title={T.inviteFriend}>
        {others.length === 0 ? (
          <p className="watch-note">{friends.data?.friends.length === 0 ? T.nobodyToInvite : T.allInvited}</p>
        ) : null}
        <ul className="watch-list">
          {others.map((friend) => (
            <PersonRow key={friend.userId} name={friend.name} line={T.friends}>
              <ActionButton
                tone="primary"
                label={`${T.invite}: ${friend.name}`}
                onAction={async () => {
                  await api.invite(room.id, friend.userId);
                  toast.success(T.invited(friend.name));
                  invited.reload();
                }}
              >
                {T.invite}
              </ActionButton>
            </PersonRow>
          ))}
        </ul>
      </Dialog>
    );
  }
  return (
    <Dialog
      key="people"
      open
      onClose={onClose}
      title={T.participants}
      description={T.summary(room.members.length, invited.people.length, free)}
      footer={
        owner && free > 0 ? (
          <Button variant="primary" icon="plus" block onClick={() => setInviting(true)}>
            {T.inviteFriend}
          </Button>
        ) : undefined
      }
    >
      <ul className="watch-list">
        {room.members.map((m) => (
          <PersonRow
            key={m.userId}
            kind={m.userId === you ? 'me' : 'taken'}
            name={m.name}
            title={m.userId === you ? T.you : m.name}
            line={m.role === 'owner' ? T.owner : m.online ? T.online : T.inRoom}
          >
            {owner && m.userId !== you ? (
              <button type="button" className="text-button text-button--danger" aria-label={`${T.remove}: ${m.name}`} onClick={() => setRemoving(m)}>
                {T.remove}
              </button>
            ) : null}
          </PersonRow>
        ))}
        {invited.people.map((p) => (
          <PersonRow key={p.userId} kind="invited" name={p.name} line={T.pendingInvite}>
            <ActionButton
              label={`${T.undoInvite}: ${p.name}`}
              onAction={() =>
                api
                  .deleteInvite(room.id, p.userId)
                  .catch((e: unknown) => {
                    // Answered in the meantime: there is nothing left to take back.
                    if (!isApiError(e, 'not_found')) throw e;
                  })
                  .finally(invited.reload)
              }
            >
              {T.undoInvite}
            </ActionButton>
          </PersonRow>
        ))}
      </ul>
    </Dialog>
  );
}

function RoomSettings({ room, owner, live, onClose }: { room: Room; owner: boolean; live: RoomLive; onClose: () => void }) {
  const toast = useToast();
  const { user } = useSession();
  const { setRoom } = useWatchData();
  const [name, setName] = useState(room.name);
  const [nameError, setNameError] = useState<string | null>(null);
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [busy, setBusy] = useState(false);
  const [leaving, setLeaving] = useState(false);

  const save = async (change: { name?: string; controlMode?: ControlMode }) => {
    setBusy(true);
    setError(null);
    setNameError(null);
    try {
      const answer = await api.updateRoom(room.id, change);
      live.setRoom(answer.room);
      toast.success(T.saved);
    } catch (e) {
      if (change.name !== undefined && isApiError(e, 'validation_failed')) setNameError(T.nameRefused);
      else setError({ value: e, id: Date.now() });
    } finally {
      setBusy(false);
    }
  };

  if (leaving) {
    return (
      <ConfirmDialog
        open
        title={owner ? T.closeTitle : T.leaveTitle}
        body={owner ? T.closeBody : T.leaveBody}
        confirmLabel={owner ? T.close : T.leave}
        onClose={() => setLeaving(false)}
        onConfirm={async () => {
          if (owner) await api.closeRoom(room.id);
          else await api.leaveRoom(room.id);
          setRoom(null);
          navigate('/watch', { replace: true });
        }}
      />
    );
  }
  return (
    <Dialog open onClose={onClose} title={T.roomSettings} description={T.closesAt(formatTime(room.expiresAt))}>
      {owner ? (
        <>
          <form
            className="watch-form"
            noValidate
            onSubmit={(event) => {
              event.preventDefault();
              const next = name.trim();
              if (!next) setNameError(S.validation.required);
              else void save({ name: next });
            }}
          >
            <TextField label={T.roomName} value={name} onChange={setName} error={nameError} maxLength={40} autoComplete="off" name="room" />
            <Button type="submit" loading={busy} disabled={name.trim() === room.name}>
              {T.saveName}
            </Button>
          </form>
          <div className="watch-choice">
            <p className="watch-choice__label">{T.whoControls}</p>
            <Segmented
              label={T.whoControls}
              value={room.controlMode}
              onChange={(controlMode) => void save({ controlMode })}
              options={[
                { value: 'owner', label: T.onlyMe },
                { value: 'members', label: T.everyone },
              ]}
            />
            <p className="watch-note">{T.controlNote}</p>
          </div>
        </>
      ) : (
        <p className="watch-note">
          {T.whoControls} {room.controlMode === 'members' ? T.everyone : room.members.find((m) => m.userId === room.ownerId)?.name}
        </p>
      )}
      {error ? <ErrorMessage key={error.id} error={error.value} /> : null}
      <Button variant="danger-ghost" block onClick={() => setLeaving(true)} aria-label={`${owner ? T.close : T.leave} (${user.displayName})`}>
        {owner ? T.close : T.leave}
      </Button>
    </Dialog>
  );
}

function Ended({ ending, name, onAgain }: { ending: Ending; name?: string; onAgain: () => void }) {
  const [title, body] = {
    closed: [T.endedClosed, T.endedBody],
    expired: [T.endedExpired, T.endedBody],
    removed: [T.endedRemoved, T.endedRemovedBody],
    replaced: [T.endedReplaced, T.endedReplacedBody],
    session: [S.errors.sessionExpired, ''],
  }[ending] as [string, string];
  return (
    <div className="watch-empty watch-empty--room">
      <SeatsGone />
      {name ? <p className="watch-note">{name}</p> : null}
      <h1 id="page-title" tabIndex={-1}>
        {title}
      </h1>
      {body ? <p>{body}</p> : null}
      {ending === 'replaced' ? (
        <Button variant="primary" block onClick={onAgain}>
          {T.openHere}
        </Button>
      ) : null}
      <ButtonLink to="/watch" variant={ending === 'replaced' ? 'secondary' : 'primary'} block replace>
        {T.backToRooms}
      </ButtonLink>
    </div>
  );
}

function SeatsGone() {
  return (
    <span className="watch-empty__sign" aria-hidden="true">
      <Icon name="seat" size={48} />
    </span>
  );
}
