export type FieldReason = "required" | "too_long" | "too_short" | "invalid" | "not_allowed";
export type FieldErrors = Record<string, FieldReason>;

const MESSAGES: Record<string, string> = {
  bad_request: "The request could not be understood.",
  validation_failed: "Some fields are missing or invalid.",
  unauthorized: "Sign in to continue.",
  invalid_credentials: "The sign-in details are not valid.",
  forbidden: "You are not allowed to do this.",
  android_only: "Only the ZUMROS TV app can use this.",
  source_in_use: "This provider account already belongs to another account.",
  source_limit_reached: "This account has the maximum number of sources.",
  invalid_friend_code: "This friend code is not valid.",
  already_friends: "You are already friends.",
  friend_request_pending: "Your request is waiting for an answer.",
  friend_request_limit: "Too many friend requests are waiting.",
  already_in_room: "Leave your current room first.",
  room_closed: "This room has ended.",
  room_full: "This room is full.",
  already_invited: "This person is already invited or in the room.",
  upgrade_required: "Open this address as a WebSocket.",
  own_source_missing: "Another account still depends on this source and has none of its own.",
  account_disabled: "This account is disabled.",
  not_found: "Not found.",
  conflict: "The request conflicts with the current state.",
  setup_complete: "Setup has already been completed.",
  user_limit_reached: "The maximum number of accounts has been reached.",
  username_taken: "This username is already taken.",
  cannot_modify_self: "You cannot disable or demote your own account.",
  precondition_failed: "The stored document has another revision.",
  payload_too_large: "The request body is too large.",
  precondition_required: "Send If-Match or If-None-Match with this request.",
  rate_limited: "Too many requests. Try again later.",
  internal: "Something went wrong. Try again later.",
  setup_disabled: "First-run setup is not enabled on this server.",
};

/** An error answered to the client as `{ "error": { code, message, fields? } }`. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message?: string,
    readonly fields?: FieldErrors,
    readonly extraBody?: Record<string, unknown>,
    readonly extraHeaders?: Record<string, string>,
  ) {
    super(message ?? MESSAGES[code] ?? MESSAGES.internal);
  }
}

export const badRequest = (message?: string) => new ApiError(400, "bad_request", message);
export const validationFailed = (fields: FieldErrors) => new ApiError(400, "validation_failed", undefined, fields);
export const unauthorized = () => new ApiError(401, "unauthorized");
export const invalidCredentials = () => new ApiError(401, "invalid_credentials");
export const forbidden = () => new ApiError(403, "forbidden");
export const notFound = () => new ApiError(404, "not_found");
export const conflict = (code: string) => new ApiError(409, code);
export const payloadTooLarge = () => new ApiError(413, "payload_too_large");
export const internal = () => new ApiError(500, "internal");
export const rateLimited = (retryAfterSeconds: number) =>
  new ApiError(429, "rate_limited", undefined, undefined, undefined, { "Retry-After": String(retryAfterSeconds) });

/** Headers on every /api response. */
export function applyApiHeaders(headers: Headers): void {
  headers.set("Cache-Control", "no-store");
  headers.set("X-Content-Type-Options", "nosniff");
  headers.set("Referrer-Policy", "no-referrer");
  headers.set("Strict-Transport-Security", "max-age=31536000");
  headers.set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
}

export function json(body: unknown, status = 200, headers?: Record<string, string>): Response {
  const response = new Response(JSON.stringify(body), { status, headers });
  response.headers.set("Content-Type", "application/json; charset=utf-8");
  return response;
}

/** A JSON response whose body is already serialized (used to avoid re-encoding stored documents). */
export function rawJson(body: string, status = 200, headers?: Record<string, string>): Response {
  const response = new Response(body, { status, headers });
  response.headers.set("Content-Type", "application/json; charset=utf-8");
  return response;
}

export function noContent(headers?: Record<string, string>): Response {
  return new Response(null, { status: 204, headers });
}

export function errorResponse(error: ApiError): Response {
  const body: Record<string, unknown> = {
    error: {
      code: error.code,
      message: error.message,
      ...(error.code === "validation_failed" && error.fields ? { fields: error.fields } : {}),
    },
    ...error.extraBody,
  };
  return json(body, error.status, error.extraHeaders);
}

export const DEFAULT_BODY_LIMIT = 64 * 1024;

/** Reads the body as UTF-8, refusing more than `limit` bytes whatever Content-Length claims. */
export async function readBodyText(request: Request, limit: number): Promise<string> {
  const declared = request.headers.get("Content-Length");
  if (declared !== null) {
    if (!/^\d+$/.test(declared)) throw badRequest();
    if (Number(declared) > limit) throw payloadTooLarge();
  }
  if (request.body === null) return "";
  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > limit) {
      await reader.cancel();
      throw payloadTooLarge();
    }
    chunks.push(value);
  }
  const bytes = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }
  try {
    return new TextDecoder("utf-8", { fatal: true, ignoreBOM: false }).decode(bytes);
  } catch {
    throw badRequest("The body is not valid UTF-8.");
  }
}

export type JsonObject = Record<string, unknown>;

export function isObject(value: unknown): value is JsonObject {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/**
 * Reads a JSON object body. The JSON content type is required: an HTML form cannot send it
 * cross-site without a CORS preflight, which this API never grants.
 */
export async function readJsonObject(request: Request, limit = DEFAULT_BODY_LIMIT): Promise<JsonObject> {
  const contentType = request.headers.get("Content-Type") ?? "";
  if (!/^application\/json\s*(;|$)/i.test(contentType)) {
    throw badRequest("Send a JSON body with Content-Type: application/json.");
  }
  const text = await readBodyText(request, limit);
  let value: unknown;
  try {
    value = JSON.parse(text);
  } catch {
    throw badRequest("The body is not valid JSON.");
  }
  if (!isObject(value)) throw badRequest("The body must be a JSON object.");
  return value;
}
