import { initial } from '../lib/format';
import type { Room } from '../lib/types';
import { S } from '../strings';

export const SEATS = 8;

/** Watch Party's sign: two seats on one foot, amber and champagne. */
export function WatchMark({ height = 34 }: { height?: number }) {
  return (
    <svg viewBox="0 0 56 30" width={(height * 56) / 30} height={height} aria-hidden="true" focusable="false">
      <path fill="#e9b765" d="M1 9.5A8.500 8.500 0 0 1 9.500 1h9A8.500 8.500 0 0 1 27 9.500V20a3.500 3.500 0 0 1-3.500 3.500h-19A3.500 3.500 0 0 1 1 20z" />
      <path fill="#f3ddb3" d="M29 9.500A8.500 8.500 0 0 1 37.500 1h9A8.500 8.500 0 0 1 55 9.500V20a3.500 3.500 0 0 1-3.500 3.500h-19A3.500 3.500 0 0 1 29 20z" />
      <rect fill="#e9b765" x="4.5" y="25.6" width="47" height="3.8" rx="1.9" />
    </svg>
  );
}

export type SeatKind = 'me' | 'taken' | 'invited' | 'free';

/** One person's place: a cinema seat with the first letter of the name. Drawn, never read aloud. */
export function Seat({ kind, name, size = 32 }: { kind: SeatKind; name?: string; size?: number }) {
  return (
    <svg className={`seat seat--${kind}`} viewBox="0 0 32 30" width={size} height={(size * 30) / 32} aria-hidden="true" focusable="false">
      <path
        className="seat__back"
        d="M1 9.5A8.500 8.500 0 0 1 9.500 1h13A8.500 8.500 0 0 1 31 9.500V20a3.500 3.500 0 0 1-3.500 3.500h-23A3.500 3.500 0 0 1 1 20z"
      />
      <rect className="seat__foot" x="4.5" y="25.6" width="23" height="3.8" rx="1.9" />
      {name ? (
        <text className="seat__letter" x="16" y="17.2" textAnchor="middle">
          {initial(name)}
        </text>
      ) : null}
    </svg>
  );
}

/** The room's eight seats: who sits, who is asked, what is free. */
export function SeatRow({ room, you, invited = room.invited ?? [], size }: { room: Room; you: string; invited?: Room['invited']; size?: number }) {
  const people = [...room.members].sort((a, b) => Number(b.userId === you) - Number(a.userId === you));
  const asked = invited ?? [];
  const free = Math.max(0, SEATS - people.length - asked.length);
  return (
    <span className="seats" role="img" aria-label={S.watch.summary(people.length, asked.length, free)}>
      {people.map((m) => (
        <Seat key={m.userId} kind={m.userId === you ? 'me' : 'taken'} name={m.name} size={size} />
      ))}
      {asked.map((p) => (
        <Seat key={p.userId} kind="invited" name={p.name} size={size} />
      ))}
      {Array.from({ length: free }, (_, i) => (
        <Seat key={`free-${i}`} kind="free" size={size} />
      ))}
    </span>
  );
}
