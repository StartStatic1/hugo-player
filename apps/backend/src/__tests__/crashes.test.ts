import { describe, it } from "node:test";
import assert from "node:assert/strict";
import os from "node:os";
import path from "node:path";
import { mkdtemp, rm } from "node:fs/promises";
import express from "express";
import { CrashStore, sanitizeCrashText } from "../crashes.js";
import { createTransferRouter } from "../routes-transfer.js";
import { createAdminRouter } from "../routes-admin.js";

async function startApp(store: CrashStore) {
  const app = express();
  app.use(express.json());
  app.use("/devices", createTransferRouter({
    playlists: () => [],
    persist: async () => {},
    verify: (id, key) => (id.toUpperCase() === "AA:BB:CC:01" && key === "KEY12345" ? "AA:BB:CC:01" : null),
    crashes: store,
  }));
  app.use("/admin", createAdminRouter({
    devices: () => ({}),
    persist: async () => {},
    adminToken: "admin-secret",
    playlistCount: () => 0,
    deleteDevice: () => {},
    getConfig: () => ({ minVersionCode: 0 }),
    setMinVersionCode: (min) => ({ minVersionCode: min }),
    resetDeviceKey: () => null,
    crashes: store,
  }));
  const server = await new Promise<import("node:http").Server>((resolve) => {
    const s = app.listen(0, "127.0.0.1", () => resolve(s));
  });
  const port = (server.address() as import("node:net").AddressInfo).port;
  return {
    base: `http://127.0.0.1:${port}`,
    close: () => new Promise<void>((resolve) => server.close(() => resolve())),
  };
}

describe("crashes store & routes", () => {
  it("redacts URLs and credentials from crash text", () => {
    const out = sanitizeCrashText("Erro abrindo http://user:pass@iptv.example.com:8080/get.php?username=joao&password=123 fim", 500);
    assert.ok(!out.includes("iptv.example.com"));
    assert.ok(!out.includes("joao"));
    assert.ok(!out.includes("123"));
    assert.ok(out.includes("[url-removida]"));
  });

  it("authenticates device, sanitizes, rate-limits, filters in admin, persists, and clears", async () => {
    const dir = await mkdtemp(path.join(os.tmpdir(), "hugo-crashes-"));
    const filePath = path.join(dir, "crashes.json");
    const store = new CrashStore({ filePath, maxEntries: 5, maxPerHour: 3 });
    const srv = await startApp(store);
    try {
      // Unauthenticated device -> 401
      const unauth = await fetch(`${srv.base}/devices/crashes`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ appVersion: "0.5.83", androidVersion: "14", deviceModel: "AI PONT BR", reason: "OOM" }),
      });
      assert.equal(unauth.status, 401);

      // Valid device -> 201 (3x ok, 4th -> 429)
      for (let i = 1; i <= 3; i++) {
        const res = await fetch(`${srv.base}/devices/crashes`, {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "x-device-id": "aa:bb:cc:01",
            "x-device-key": "KEY12345",
          },
          body: JSON.stringify({
            appVersion: "0.5.83",
            versionCode: 88,
            androidVersion: "14",
            deviceManufacturer: "Changhong",
            deviceModel: "AI PONT BR",
            lastStep: `Player ao vivo: canal ${i}`,
            reason: "O Android fechou o app por falta de memória.",
            exitDetail: "exitReason=3 status=9 rss=310MB pss=180MB",
            summary: "stack http://secret.tv/live/u/p/1.ts",
          }),
        });
        assert.equal(res.status, 201);
      }

      const limited = await fetch(`${srv.base}/devices/crashes`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-device-id": "AA:BB:CC:01",
          "x-device-key": "KEY12345",
        },
        body: JSON.stringify({
          appVersion: "0.5.83",
          androidVersion: "14",
          deviceModel: "AI PONT BR",
          reason: "4th in same hour",
        }),
      });
      assert.equal(limited.status, 429);

      // Admin without token -> 401
      const noAdmin = await fetch(`${srv.base}/admin/crashes`);
      assert.equal(noAdmin.status, 401);

      // Admin GET with filter
      const listRes = await fetch(`${srv.base}/admin/crashes?model=changhong&version=0.5.83`, {
        headers: { "x-admin-token": "admin-secret" },
      });
      assert.equal(listRes.status, 200);
      const data = await listRes.json() as any;
      assert.equal(data.total, 3);
      assert.equal(data.filtered, 3);
      assert.equal(data.byModel[0].model, "Changhong AI PONT BR");
      assert.equal(data.byModel[0].count, 3);
      assert.ok(!data.crashes[0].summary.includes("secret.tv"));

      // Persistence round-trip
      await store.flush();
      const reloaded = new CrashStore({ filePath });
      const reList = await reloaded.list();
      assert.equal(reList.total, 3);

      // Admin DELETE
      const delRes = await fetch(`${srv.base}/admin/crashes`, {
        method: "DELETE",
        headers: { "x-admin-token": "admin-secret" },
      });
      assert.equal(delRes.status, 200);
      const after = await (await fetch(`${srv.base}/admin/crashes`, {
        headers: { "x-admin-token": "admin-secret" },
      })).json() as any;
      assert.equal(after.total, 0);
    } finally {
      await srv.close();
      await rm(dir, { recursive: true, force: true });
    }
  });
});
