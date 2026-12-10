import { randomBytes } from "./crypto";
import type { Env } from "./env";
import { codeHash } from "./secrets";

const ALPHABET = "ABCDEFGHJKMNPQRSTVWXYZ23456789";
const CODE = /^[ABCDEFGHJKMNPQRSTVWXYZ23456789]{8}$/;

export type CodeKind = "invite" | "signin";

export const CODE_TTL_MS: Record<CodeKind, number> = {
  invite: 7 * 24 * 60 * 60 * 1000,
  signin: 10 * 60 * 1000,
};

/** Eight characters from the alphabet, shown as XXXX-XXXX. */
export function generateCode(): string {
  let code = "";
  while (code.length < 8) {
    for (const byte of randomBytes(16)) {
      // 240 = 8 × 30: rejecting the top values keeps every character equally likely.
      if (byte < 240 && code.length < 8) code += ALPHABET[byte % ALPHABET.length];
    }
  }
  return `${code.slice(0, 4)}-${code.slice(4)}`;
}

/** Accepts any case, with or without the dash or spaces; `null` when it cannot be a code. */
export function normalizeCode(input: string): string | null {
  const code = input.replace(/[\s-]/g, "").toUpperCase();
  return CODE.test(code) ? code : null;
}

export interface NewCode {
  code: string;
  expiresAt: number;
  statements: D1PreparedStatement[];
}

/**
 * Prepares a new code for `userId`. A new invite replaces the user's unused ones; sign-in
 * codes are independent and each works once.
 */
export async function prepareCode(
  env: Env,
  kind: CodeKind,
  userId: string,
  createdBy: string | null,
  now: number,
): Promise<NewCode> {
  const code = generateCode();
  const hash = await codeHash(env, normalizeCode(code) as string);
  const expiresAt = now + CODE_TTL_MS[kind];
  const statements: D1PreparedStatement[] = [];
  if (kind === "invite") {
    statements.push(
      env.DB.prepare("DELETE FROM codes WHERE user_id = ?1 AND kind = 'invite' AND used_at IS NULL").bind(userId),
    );
  }
  statements.push(
    env.DB.prepare(
      "INSERT INTO codes (hash, kind, user_id, created_by, created_at, expires_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
    ).bind(hash, kind, userId, createdBy, now, expiresAt),
  );
  return { code, expiresAt, statements };
}
