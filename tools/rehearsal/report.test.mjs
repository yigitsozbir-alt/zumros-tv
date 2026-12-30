// What a rehearsal says about itself. Run: node --test tools/rehearsal/report.test.mjs
import assert from "node:assert/strict";
import { test } from "node:test";
import { masked, page, passed, reason, summary } from "./report.mjs";

const PART = { copy: "A copy", half: "Half a copy", tables: "New tables", back: "Back" };
const parts = (...ended) => [
  { area: "backup", name: PART.half, begun: ended.length > 0, ended: ended[0] ?? false },
  { area: "backup", name: PART.copy, begun: ended.length > 1, ended: ended[1] ?? false },
  { area: "migration", name: PART.tables, begun: ended.length > 2, ended: ended[2] ?? false },
  { area: "rollback", name: PART.back, begun: ended.length > 3, ended: ended[3] ?? false },
];
const ok = (part, name = "a check") => ({ part, name, ok: true });
const all = [ok(PART.half), ok(PART.copy), ok(PART.copy), ok(PART.tables), ok(PART.back)];
const whole = { place: "somewhere", parts: parts(true, true, true, true), results: all, skipped: [], seconds: 125 };
const told = (run) => summary({ ...whole, ...run });
const line = (lines, start) => lines.find((each) => each.startsWith(start));

test("each thing the owner asked about has a line of its own", () => {
  const lines = told({});
  assert.equal(line(lines, "Yedekleme"), "Yedekleme: BAŞARILI, 3 kontrol");
  assert.equal(line(lines, "Migration"), "Migration: BAŞARILI, 1 kontrol");
  assert.equal(line(lines, "Geri dönüş"), "Geri dönüş (rollback): BAŞARILI, 1 kontrol");
  assert.equal(line(lines, "SONUÇ"), "SONUÇ: hepsi geçti, 5 kontrol");
  assert.equal(line(lines, "Başarısız"), "Başarısız: yok");
  assert.equal(line(lines, "Atlanan"), "Atlanan: yok");
  assert.equal(line(lines, "Süre"), "Süre: 2 dk 5 sn");
  assert.match(lines[0], /somewhere/);
  assert.ok(passed(whole));
});

test("a failed check fails its own area and no other, and is named", () => {
  const lines = told({ results: [...all, { part: PART.copy, name: "the copy holds every row", ok: false }] });
  assert.equal(line(lines, "Yedekleme"), "Yedekleme: BAŞARISIZ, 4 kontrol, geçmeyen 1");
  assert.equal(line(lines, "Migration"), "Migration: BAŞARILI, 1 kontrol");
  assert.equal(line(lines, "SONUÇ"), "SONUÇ: GEÇMEDİ");
  assert.equal(line(lines, "Başarısız"), "Başarısız: 1");
  assert.ok(lines.includes("  - A copy: the copy holds every row"));
  assert.ok(!passed({ ...whole, results: [...all, { part: PART.copy, name: "x", ok: false }] }));
});

test("what was not gone through to its end never counts as passed", () => {
  const lines = told({ parts: parts(true, true, false), results: all.slice(0, 3), stopped: "New tables: no answer" });
  assert.equal(line(lines, "Yedekleme"), "Yedekleme: BAŞARILI, 3 kontrol");
  assert.equal(line(lines, "Migration"), "Migration: YARIM KALDI, 0 kontrol geçti");
  assert.equal(line(lines, "Geri dönüş"), "Geri dönüş (rollback): YAPILMADI");
  assert.equal(line(lines, "SONUÇ"), "SONUÇ: GEÇMEDİ");
  assert.equal(line(lines, "Durduğu yer"), "Durduğu yer: New tables: no answer");
  // One of the two parts of an area is not the area.
  const half = told({ parts: parts(true), results: all.slice(0, 1), stopped: "no answer" });
  assert.equal(line(half, "Yedekleme"), "Yedekleme: YARIM KALDI, 1 kontrol geçti");
  // Nor is a part that went by without a check.
  assert.equal(line(told({ results: all.slice(0, 4) }), "Geri dönüş"), "Geri dönüş (rollback): YAPILMADI");
  assert.equal(line(told({ results: all.slice(0, 4) }), "SONUÇ"), "SONUÇ: GEÇMEDİ");
  const both = told({ parts: parts(true, false), results: [ok(PART.half), { ...ok(PART.copy), ok: false }], stopped: "x" });
  assert.equal(line(both, "Yedekleme"), "Yedekleme: BAŞARISIZ, 2 kontrol, geçmeyen 1; yarım kaldı");
  assert.ok(!passed({ ...whole, stopped: "after the last part" }));
});

test("what was skipped is named with the reason", () => {
  const lines = told({ skipped: [{ name: "Its own tests", why: "not here" }] });
  assert.equal(line(lines, "Atlanan"), "Atlanan: 1");
  assert.ok(lines.includes("  - Its own tests: not here"));
});

test("what is left is listed, and nothing is said about it where nothing can be left", () => {
  const lines = told({ left: ["Worker x-prova", "x-prova-backup-1"] });
  assert.equal(line(lines, "Silinmedi"), "Silinmedi, duruyor: 2");
  assert.ok(lines.includes("  - x-prova-backup-1"));
  assert.equal(line(told({}), "Silinmedi"), undefined);
});

test("what was made and deleted on the way is listed too, and what a restored database was compared with is said", () => {
  const lines = told({ left: ["Worker x-prova", "x-prova"], removed: ["x-prova-backup-1"], compared: ["Kopya x: 8 tablo, beklenmeyen fark yok"] });
  assert.equal(line(lines, "Yolda silinen"), "Yolda silinen, provanın kendi yaptığı: 1");
  assert.ok(lines.includes("  - x-prova-backup-1"));
  assert.equal(line(lines, "Geri yüklenen"), "Geri yüklenen veritabanı, kaynağıyla: 1");
  assert.ok(lines.includes("  - Kopya x: 8 tablo, beklenmeyen fark yok"));
  for (const start of ["Yolda silinen", "Geri yüklenen"]) assert.equal(line(told({}), start), undefined);
});

test("whether it was apart from the live project comes first", () => {
  const lines = told({ parts: [...whole.parts, { area: "apart", name: "Apart", begun: true, ended: true }], results: [...all, ok("Apart")] });
  assert.equal(lines[2], "Canlı projeden ayrılık: BAŞARILI, 1 kontrol");
});

test("nothing that belongs to the account, and no key, gets into the log", () => {
  const account = "0123456789abcdef".repeat(2);
  const id = "1b4e28ba-2fa1-41d2-883f-0016d3cca427";
  const key = "Zm9vYmFyMDEyMzQ1Njc4OUFCQ0RFRmdoaWprbG0";
  for (const secret of [account, id, key, `${key}/+${key}=`, `x-prova.somebody.${"workers.dev"}`]) {
    const text = masked(`before https://${secret}/accounts/${account}/d1/database/${id} "${secret}" after`);
    assert.ok(!text.includes(secret), text);
    assert.match(text, /^before .* after$/);
  }
  assert.equal(masked("token short-but-known here", ["short-but-known"]), "token … here");
  const kept = "zumros-tv-prova-backup-20261230-071510-45912beb holds 13 tables, sha256 9f86d081884c7d65 at /opt/buildhome/repo/tools/rehearsal/rehearse.mjs:381:3";
  assert.equal(masked(kept, [undefined, ""]), kept);
});

test("the place where it stopped gives the reason that Cloudflare gave, and otherwise the first line", () => {
  const said = `wrangler.mjs d1 list --json: ✘ [ERROR] A request to the Cloudflare API (/accounts/x/d1/database) failed.

  Authentication error [code: 10000]

  If you think this is a bug, please open an issue
  Another thing [code: 7003]`;
  assert.equal(reason(said), "✘ [ERROR] A request to the Cloudflare API (/accounts/x/d1/database) failed. Authentication error [code: 10000]");
  assert.equal(reason("Yeni yüklenen sürüm cevap vermedi.\nmore"), "Yeni yüklenen sürüm cevap vermedi.");
  assert.equal(reason("[code: 1]"), "[code: 1]");
  assert.equal(reason("x".repeat(1000)).length, 300);
});

test("wrangler's colours do not get into the log", () => {
  assert.equal(masked("\u001b[31m✘ \u001b[41;31m[\u001b[41;97mERROR\u001b[41;31m]\u001b[0m \u001b[1mNo [such] thing\u001b[0m"), "✘ [ERROR] No [such] thing");
});

test("the page shows the log as text, whatever is in it", () => {
  const html = page(["SONUÇ: hepsi geçti", "ok   <script>made(1)</script> & more"]);
  assert.match(html, /&lt;script&gt;made\(1\)&lt;\/script&gt; &amp; more/);
  assert.doesNotMatch(html, /<script/);
  assert.match(html, /<meta name="viewport"/);
});
