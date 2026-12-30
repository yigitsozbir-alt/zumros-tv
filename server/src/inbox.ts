import type { Env } from "./env";
import { notice } from "./live";
import { refreshRoomsOf } from "./rooms";

export function inboxStub(env: Env, userId: string) {
  return env.INBOX.get(env.INBOX.idFromName(userId));
}

/**
 * Tells the devices these people have on that their rooms, invitations or friends are new, except
 * the device that made them so. A device that missed it looks again by itself later (docs/api.md §4.6).
 */
export async function tellPeople(env: Env, userIds: Iterable<string>, byDevice: string): Promise<void> {
  await Promise.all([...new Set(userIds)].map((id) => notice("An inbox", () => inboxStub(env, id).changed(byDevice))));
}

/** Ends what the signed-out devices of `userId` still have open. */
export function checkInbox(env: Env, userId: string): Promise<void> {
  return notice("An inbox", () => inboxStub(env, userId).check());
}

/** After a sign-out, a revocation or a new name: everything `userId` has open learns it at once. */
export async function refreshPerson(env: Env, userId: string): Promise<void> {
  await Promise.all([refreshRoomsOf(env, userId), checkInbox(env, userId)]);
}
