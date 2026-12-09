/** Invite and sign-in codes (docs/api.md §2.5). */
export const CODE_ALPHABET = 'ABCDEFGHJKMNPQRSTVWXYZ23456789';
const CODE_PATTERN = new RegExp(`^[${CODE_ALPHABET}]{8}$`);

/** Upper case, without spaces or dashes of any kind. */
export function normalizeCode(input: string): string {
  return input.toUpperCase().replace(/[\s\-‐‑‒–—−]/g, '');
}

export function isValidCode(input: string): boolean {
  return CODE_PATTERN.test(normalizeCode(input));
}

/** `XXXX-XXXX` for a complete code; anything else is returned normalized. */
export function formatCode(input: string): string {
  const code = normalizeCode(input);
  return code.length === 8 ? `${code.slice(0, 4)}-${code.slice(4)}` : code;
}
