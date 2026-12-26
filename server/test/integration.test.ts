import { describe, expect, it } from "vitest";
import {
  ADMIN,
  USER,
  call,
  expectError,
  loginAndroid,
  loginWeb,
  passwordSetup,
  setupAdmin,
} from "./helpers";

/**
 * The end-to-end scenario: an admin and a normal user, each with Android devices and a
 * source of their own that the other never sees. Usernames are synthetic test accounts.
 */
describe("integration scenario", () => {
  it("walks from setup to a revoked TV", async () => {
    // (1) The admin signs in on Android and in the panel.
    await setupAdmin();
    const adminPhone = await loginAndroid(ADMIN.username, ADMIN.password, "android-phone", "Admin phone");
    const panel = await loginWeb(ADMIN.username, ADMIN.password);
    expect((await call("GET", "/me", { cookie: panel.cookie })).body.user.role).toBe("admin");

    // The admin creates the second account; its invite is handed over out of band.
    const created = await call("POST", "/admin/users", {
      cookie: panel.cookie,
      body: { username: USER.username, displayName: USER.displayName, role: "user" },
    });
    expect(created.status).toBe(201);
    const userId: string = created.body.user.id;

    // (2) The admin adds their own source in the panel. (3) Nobody else gets it.
    const added = await call("POST", "/me/sources", {
      cookie: panel.cookie,
      body: {
        name: "Admin's provider",
        kind: "xtream",
        xtream: { server: "http://example.com:8080", username: "admin-account", password: "admin-password" },
      },
    });
    expect(added.status).toBe(201);
    const adminSource = added.body.source;

    // (4) The user accepts the invite, signs in on a phone, and signs in the TV with a code.
    const prelogin = await call("POST", "/auth/prelogin", { body: { username: USER.username } });
    expect(prelogin.body.kdf.iterations).toBe(600000);
    const accepted = await call("POST", "/auth/accept-invite", {
      body: { code: created.body.invite.code, password: await passwordSetup(USER.password) },
    });
    expect(accepted.body).toEqual({ username: USER.username });
    const phone = await loginAndroid(USER.username, USER.password, "android-phone", "User phone");
    const code = await call("POST", "/me/signin-codes", { token: phone.token });
    expect(code.status).toBe(201);
    const tvLogin = await call("POST", "/auth/code-login", {
      body: { code: code.body.code, client: "android", device: { name: "Living room TV", platform: "android-tv", appVersion: "0.2.0" } },
    });
    expect(tvLogin.status).toBe(200);
    const tv = { token: tvLogin.body.token as string, deviceId: tvLogin.body.session.device.id as string };
    expect(tvLogin.body.session.user.id).toBe(userId);

    // (5) The user adds their own source from a browser; both of their devices get it, and only it.
    expect((await call("GET", "/catalog", { token: phone.token })).body.sources).toEqual([]);
    const userPanel = await loginWeb(USER.username, USER.password);
    const own = await call("POST", "/me/sources", {
      cookie: userPanel.cookie,
      body: {
        name: "User's provider",
        kind: "xtream",
        xtream: { server: "http://example.com:8080", username: "user-account", password: "user-password" },
      },
    });
    expect(own.status).toBe(201);
    const source = own.body.source;
    const expected = {
      id: source.id,
      name: "User's provider",
      kind: "xtream",
      position: source.position,
      version: 1,
      updatedAt: source.updatedAt,
      xtream: { server: "http://example.com:8080", username: "user-account", password: "user-password" },
    };
    for (const token of [phone.token, tv.token]) {
      const catalog = await call("GET", "/catalog", { token });
      expect(catalog.body.sources).toEqual([expected]);
    }

    // (6) Neither account can read or touch the other's source; the administrator is no exception.
    for (const [cookie, id] of [
      [userPanel.cookie, adminSource.id],
      [panel.cookie, source.id],
    ] as const) {
      for (const [method, path, body] of [
        ["GET", `/me/sources/${id}`, undefined],
        ["PATCH", `/me/sources/${id}`, { name: "Mine now" }],
        ["DELETE", `/me/sources/${id}`, undefined],
        ["POST", `/me/sources/${id}/refresh`, undefined],
        ["POST", `/me/sources/${id}/test`, undefined],
      ] as const) {
        expectError(await call(method, path, { cookie, body }), 404, "not_found");
      }
    }
    expectError(await call("GET", "/admin/users", { cookie: userPanel.cookie }), 403, "forbidden");

    // (7) + (8) The phone and the TV each hold the catalog and its ETag; a repeat is a 304.
    const phoneCatalog = await call("GET", "/catalog", { token: phone.token });
    const tvCatalog = await call("GET", "/catalog", { token: tv.token });
    const phoneEtag = phoneCatalog.headers.get("ETag") as string;
    const tvEtag = tvCatalog.headers.get("ETag") as string;
    expect(phoneEtag).toMatch(/^W\/"c\d+"$/);
    expect(tvEtag).toBe(phoneEtag);
    expect((await call("GET", "/catalog", { token: phone.token, headers: { "If-None-Match": phoneEtag } })).status).toBe(304);
    expect((await call("GET", "/catalog", { token: tv.token, headers: { "If-None-Match": tvEtag } })).status).toBe(304);

    // (9) The user disables the source.
    const disabled = await call("PATCH", `/me/sources/${source.id}`, { cookie: userPanel.cookie, body: { enabled: false } });
    expect(disabled.body.source.enabled).toBe(false);

    // (10) Both devices' next sync drops it, under a new ETag.
    for (const [token, etag] of [
      [phone.token, phoneEtag],
      [tv.token, tvEtag],
    ] as const) {
      const next = await call("GET", "/catalog", { token, headers: { "If-None-Match": etag } });
      expect(next.status).toBe(200);
      expect(next.body.sources).toEqual([]);
      expect(next.headers.get("ETag")).not.toBe(etag);
    }

    // (11) The admin revokes the TV: it is signed out at once, the phone keeps working.
    const devices = await call("GET", "/admin/devices", { cookie: panel.cookie });
    expect(devices.body.devices.find((d: { id: string }) => d.id === tv.deviceId)).toMatchObject({
      username: USER.username,
      platform: "android-tv",
      name: "Living room TV",
    });
    expect((await call("POST", `/admin/devices/${tv.deviceId}/revoke`, { cookie: panel.cookie })).status).toBe(204);
    expectError(await call("GET", "/catalog", { token: tv.token }), 401, "unauthorized");
    const stillThere = await call("GET", "/catalog", { token: phone.token });
    expect(stillThere.status).toBe(200);
    expect(stillThere.body.sources).toEqual([]);

    // Re-enabling brings the source back to the phone only.
    await call("PATCH", `/me/sources/${source.id}`, { token: phone.token, body: { enabled: true } });
    expect((await call("GET", "/catalog", { token: phone.token })).body.sources).toHaveLength(1);
    expectError(await call("GET", "/catalog", { token: tv.token }), 401, "unauthorized");

    expect((await call("GET", "/catalog", { token: adminPhone.token })).body.sources).toMatchObject([{ id: adminSource.id }]);

    const mine = await call("GET", "/me/devices", { token: phone.token });
    const tvRow = mine.body.devices.find((d: { id: string }) => d.id === tv.deviceId);
    expect(tvRow.revokedAt).toEqual(expect.any(Number));

    const audit = await call("GET", "/admin/audit?limit=200", { cookie: panel.cookie });
    const actions = audit.body.entries.map((e: { action: string }) => e.action);
    for (const action of [
      "setup.complete",
      "auth.login",
      "user.create",
      "invite.create",
      "source.create",
      "invite.accept",
      "signin_code.create",
      "auth.code_login",
      "source.update",
      "device.revoke",
    ]) {
      expect(actions, action).toContain(action);
    }
  });
});
