import { useMemo, useState, type FormEvent } from 'react';
import { ErrorMessage } from '../components/Alert';
import { Button } from '../components/Button';
import { Checkbox, TextField } from '../components/Field';
import { useToast } from '../components/Toast';
import { api, isApiError } from '../lib/api';
import { fieldErrors } from '../lib/errors';
import { navigate, useLocation } from '../lib/router';
import type { ControlMode } from '../lib/types';
import { LANGUAGE, S } from '../strings';
import { useWatchData } from './data';
import { roomPath } from './RoomsPage';
import { SEATS } from './Seats';
import { WatchTitle } from './WatchShell';

const T = S.watch;
const OWN = 'own';

function tonight(): string {
  const day = new Intl.DateTimeFormat(LANGUAGE, { weekday: 'long', timeZone: 'Europe/Istanbul' }).format(new Date());
  return T.nightOf(day);
}

export function NewRoomPage() {
  const { friends } = useWatchData();
  const { query } = useLocation();
  const toast = useToast();
  const presets = useMemo(() => [tonight(), ...T.presets], []);
  const [preset, setPreset] = useState(presets[0] as string);
  const [own, setOwn] = useState('');
  const [mode, setMode] = useState<ControlMode>('members');
  const [chosen, setChosen] = useState<Set<string>>(() => new Set(query.getAll('kim')));
  const [nameError, setNameError] = useState<string | null>(null);
  const [error, setError] = useState<{ value: unknown; id: number } | null>(null);
  const [busy, setBusy] = useState(false);
  const people = friends.data?.friends ?? [];

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (busy) return;
    const name = (preset === OWN ? own : preset).trim();
    setError(null);
    setNameError(name ? null : S.validation.required);
    if (!name) return;
    setBusy(true);
    try {
      const { room } = await api.createRoom({ name, controlMode: mode });
      for (const friend of people.filter((p) => chosen.has(p.userId))) {
        await api.invite(room.id, friend.userId).catch(() => toast.error(T.inviteFailed(friend.name)));
      }
      navigate(roomPath(room.id), { replace: true });
    } catch (e) {
      setBusy(false);
      if (isApiError(e, 'validation_failed') && fieldErrors(e, { name: 'name' }).name) {
        setPreset(OWN);
        setNameError(T.nameRefused);
      } else setError({ value: e, id: Date.now() });
    }
  };

  return (
    <>
      <WatchTitle title={T.createRoom} back="/watch" />
      <p className="watch-lead">{T.newRoomLead}</p>
      <form className="watch-form" onSubmit={submit} noValidate>
        <fieldset className="watch-choice">
          <legend>{T.roomName}</legend>
          <div className="chips">
            {[...presets, OWN].map((value) => (
              <label key={value} className="chip">
                <input type="radio" name="preset" checked={preset === value} onChange={() => setPreset(value)} />
                <span>{value === OWN ? T.ownName : value}</span>
              </label>
            ))}
          </div>
          {preset === OWN ? (
            <TextField label={T.ownName} value={own} onChange={setOwn} error={nameError} maxLength={40} autoComplete="off" name="room" autoFocus />
          ) : null}
        </fieldset>
        <fieldset className="watch-choice">
          <legend>{T.whoControls}</legend>
          {(
            [
              ['owner', T.onlyMe, T.onlyMeBody],
              ['members', T.everyone, T.everyoneBody],
            ] as const
          ).map(([value, label, body]) => (
            <label key={value} className="option">
              <input type="radio" name="mode" checked={mode === value} onChange={() => setMode(value)} />
              <span className="watch-row__text">
                <span className="watch-row__title">{label}</span>
                <span className="watch-row__line">{body}</span>
              </span>
            </label>
          ))}
          <p className="watch-note">{T.controlNote}</p>
        </fieldset>
        <fieldset className="watch-choice">
          <legend>{T.whoToInvite}</legend>
          {people.length === 0 ? <p className="watch-note">{T.nobodyToInvite}</p> : null}
          {people.map((p) => (
            <Checkbox
              key={p.userId}
              label={p.name}
              checked={chosen.has(p.userId)}
              disabled={!chosen.has(p.userId) && chosen.size >= SEATS - 1}
              onChange={(on) => {
                const next = new Set(chosen);
                if (on) next.add(p.userId);
                else next.delete(p.userId);
                setChosen(next);
              }}
            />
          ))}
        </fieldset>
        {error ? <ErrorMessage key={error.id} error={error.value} /> : null}
        <Button type="submit" variant="primary" block loading={busy} loadingLabel={T.building}>
          {T.build}
        </Button>
      </form>
    </>
  );
}
