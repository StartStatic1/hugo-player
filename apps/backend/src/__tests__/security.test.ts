import { test } from "node:test";
import assert from "node:assert/strict";
import { createSecurity, type SecurityStore, BAN_THRESHOLD, ADMIN_IP_TTL_MS, normalizeIp } from "../security.js";

function mk(allow: string[] = []) {
  let t = Date.parse("2026-11-04T18:00:00Z");
  const store: SecurityStore = { events: [], bans: {} };
  const s = createSecurity({ store: () => store, persist: () => {}, adminToken: "secret-token", allowIps: new Set(allow), now: () => t });
  return { s, store, tick: (ms: number) => (t += ms) };
}

test("5 falhas de admin em 10 min → banido 24 h; alerta agrupado com contagem", () => {
  const { s, store } = mk();
  for (let i = 0; i < BAN_THRESHOLD; i++) s.record("admin_401", "1.2.3.4");
  assert.ok(s.activeBan("1.2.3.4"));
  assert.equal(store.events.length, 1);
  assert.equal(store.events[0].count, BAN_THRESHOLD);
});

test("eventos espalhados (mais de 10 min) não banem", () => {
  const { s, tick } = mk();
  for (let i = 0; i < 6; i++) { s.record("rate_429", "5.5.5.5"); tick(3 * 60 * 1000); }
  assert.equal(s.activeBan("5.5.5.5"), null);
});

test("IP da lista segura nunca é banido; ban expira em 24 h; unban", () => {
  const { s, tick } = mk(["177.87.13.180"]);
  for (let i = 0; i < 10; i++) s.record("admin_401", "177.87.13.180");
  assert.equal(s.activeBan("177.87.13.180"), null);
  for (let i = 0; i < 5; i++) s.record("device_burst", "9.9.9.9");
  assert.ok(s.activeBan("9.9.9.9"));
  assert.equal(s.unban("9.9.9.9"), true);
  assert.equal(s.activeBan("9.9.9.9"), null);
  s.ban("8.8.8.8", "manual", false);
  tick(24 * 3600 * 1000 + 1);
  assert.equal(s.activeBan("8.8.8.8"), null);
});

test("token de admin válido passa mesmo com IP banido", () => {
  const { s } = mk();
  s.ban("7.7.7.7", "x", false);
  const mw = s.middleware(new Set(), () => "7.7.7.7");
  const call = (token?: string) => {
    let status = 0, nexted = false;
    const req: any = { header: (h: string) => (h === "x-admin-token" ? token : undefined), path: "/admin/devices" };
    const res: any = { status: (c: number) => { status = c; return { json: () => {} }; }, on: () => {} };
    mw(req, res, () => { nexted = true; });
    return nexted ? 200 : status;
  };
  assert.equal(call(), 403);
  assert.equal(call("wrong"), 403);
  assert.equal(call("secret-token"), 200);
});

function adminReq(ip: string, token?: string) {
  return { ip, header: (h: string) => (h === "x-admin-token" ? token : undefined) } as any;
}

test("token de admin válido recorda o IP e impede banimento manual e automático por 7 dias", () => {
  const { s, tick } = mk();
  assert.equal(s.validAdmin(adminReq("177.87.14.140")), false);
  assert.equal(s.isRecentAdminIp("177.87.14.140"), false);
  assert.equal(s.validAdmin(adminReq("177.87.14.140", "secret-token")), true);
  assert.equal(s.isRecentAdminIp("177.87.14.140"), true);
  assert.equal(s.isRecentAdminIp("::ffff:177.87.14.140"), true);
  assert.equal(s.ban("177.87.14.140", "manual pelo painel", false), null);
  assert.equal(s.ban("::ffff:177.87.14.140", "manual", false), null);
  for (let i = 0; i < BAN_THRESHOLD; i++) s.record("admin_401", "177.87.14.140");
  assert.equal(s.activeBan("177.87.14.140"), null);
  for (let i = 0; i < BAN_THRESHOLD; i++) s.record("admin_401", "9.9.9.9");
  assert.ok(s.activeBan("9.9.9.9"));
  tick(ADMIN_IP_TTL_MS + 1);
  assert.equal(s.isRecentAdminIp("177.87.14.140"), false);
  assert.ok(s.ban("177.87.14.140", "manual", false));
});

test("wouldSelfBan recusa o IP do próprio pedido mesmo antes de estar no histórico", () => {
  const { s } = mk();
  assert.equal(s.wouldSelfBan("10.1.2.3", "10.1.2.3"), true);
  assert.equal(s.wouldSelfBan("::ffff:10.1.2.3", "10.1.2.3"), true);
  assert.equal(s.wouldSelfBan("10.1.2.4", "10.1.2.3"), false);
  s.validAdmin(adminReq("10.8.8.8", "secret-token"));
  assert.equal(s.wouldSelfBan("10.8.8.8", "1.1.1.1"), true);
});

test("normalizeIp remove prefixo IPv4-mapeado e ignora maiúsculas", () => {
  assert.equal(normalizeIp("::ffff:177.87.14.140"), "177.87.14.140");
  assert.equal(normalizeIp("  2001:DB8::1  "), "2001:db8::1");
});
