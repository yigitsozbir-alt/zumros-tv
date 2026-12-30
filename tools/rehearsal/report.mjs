// What a rehearsal says at its end, in the owner's language and short enough for one picture of a
// phone's screen: each thing by itself, what failed and what was skipped by name. What was not
// gone through to its end never counts as passed.

const AREAS = {
  apart: "Canlı projeden ayrılık",
  setup: "Bugünkü sürümün kurulumu",
  backup: "Yedekleme",
  migration: "Migration",
  update: "Yeni sürüm",
  rollback: "Geri dönüş (rollback)",
  restore: "Geri yükleme",
  time: "Zamanda geri alma (Time Travel)",
};

/** `known`: values that may not appear. The rest is known by its form: the account's number, ids, addresses, keys. */
export function masked(text, known = []) {
  const isKey = (word) => /\d/.test(word) && /[a-z]/.test(word) && /[A-Z]/.test(word);
  return known
    .filter(Boolean)
    .reduce((left, value) => left.replaceAll(value, "…"), text.replace(/\u001b\[[\d;]*m/g, ""))
    .replace(/[\w.-]+\.workers\.dev/g, "….workers.dev")
    .replace(/\b[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\b/gi, "…")
    .replace(/\b[0-9a-f]{32,}\b/gi, "…")
    .replace(/[\w+/=-]{32,}/g, (word) => (isKey(word) ? "…" : word));
}

/** An error in one line: the reason that Cloudflare gave, with the line before it, or else its first line. */
export function reason(message) {
  const lines = message.split("\n").map((line) => line.trim()).filter(Boolean);
  const at = lines.findIndex((line) => /\[code: \d+\]/.test(line));
  return (at > 0 ? `${lines[at - 1].replace(/^.*?(?=✘)/, "")} ${lines[at]}` : lines[0]).slice(0, 300);
}

function verdict(own, checks) {
  const failed = checks.filter((check) => !check.ok).length;
  const whole = own.every((part) => part.ended);
  if (failed > 0) return `BAŞARISIZ, ${checks.length} kontrol, geçmeyen ${failed}${whole ? "" : "; yarım kaldı"}`;
  if (whole && checks.length > 0) return `BAŞARILI, ${checks.length} kontrol`;
  return own.some((part) => part.begun) && !whole ? `YARIM KALDI, ${checks.length} kontrol geçti` : "YAPILMADI";
}

const areas = ({ parts, results }) =>
  Object.keys(AREAS).flatMap((area) => {
    const own = parts.filter((part) => part.area === area);
    if (own.length === 0) return [];
    return [{ area, verdict: verdict(own, results.filter((result) => own.some((part) => part.name === result.part))) }];
  });

/** Everything that was planned was gone through, and nothing failed. */
export const passed = (run) => run.stopped === undefined && areas(run).every((each) => each.verdict.startsWith("BAŞARILI"));

const listed = (title, entries) => (entries.length === 0 ? [`${title}: yok`] : [`${title}: ${entries.length}`, ...entries.map((entry) => `  - ${entry}`)]);

/**
 * `parts`: `{ area, name, begun, ended }` for everything that was planned; `results`:
 * `{ part, name, ok }`; `skipped`: `{ name, why }`; `stopped`: where and why it ended early;
 * `compared`: how a restored database stood beside its copy; `left`: what stays where the rehearsal
 * ran; `removed`: what it made there and deleted again; `asked`: a line on the commands it gave.
 */
export function summary(run) {
  const { place, results, skipped, stopped, compared = [], left, removed = [], asked, seconds } = run;
  return [
    `PROVA (${place})`,
    `SONUÇ: ${passed(run) ? `hepsi geçti, ${results.length} kontrol` : "GEÇMEDİ"}`,
    ...areas(run).map((each) => `${AREAS[each.area]}: ${each.verdict}`),
    ...(stopped === undefined ? [] : [`Durduğu yer: ${stopped}`]),
    ...(compared.length === 0 ? [] : listed("Geri yüklenen veritabanı, kaynağıyla", compared)),
    ...listed("Başarısız", results.filter((result) => !result.ok).map((result) => `${result.part}: ${result.name}`)),
    ...listed("Atlanan", skipped.map(({ name, why }) => `${name}: ${why}`)),
    ...(left === undefined ? [] : listed("Silinmedi, duruyor", left)),
    ...(removed.length === 0 ? [] : listed("Yolda silinen, provanın kendi yaptığı", removed)),
    ...(asked === undefined ? [] : [asked]),
    `Süre: ${Math.floor(seconds / 60)} dk ${seconds % 60} sn`,
  ];
}

export const STYLE = `body { margin: 0; padding: 16px; background: #170f19; color: #fff; }
pre { margin: 0; font: 14px/1.5 ui-monospace, monospace; white-space: pre-wrap; overflow-wrap: anywhere; }
`;

/** The log as a page that a phone can read. */
export function page(lines) {
  const text = lines.join("\n").replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
  return `<!doctype html>
<html lang="tr">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>ZUMROS TV provası</title>
<link rel="stylesheet" href="/log.css">
<pre>${text}</pre>
</html>
`;
}
