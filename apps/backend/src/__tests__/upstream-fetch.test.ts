import { test } from "node:test";
import assert from "node:assert/strict";
import {
  PLAYER_API_TIMEOUT_MS,
  GET_PHP_TIMEOUT_MS,
  isMetadataUrl,
  isNetworkFailure,
  fetchDirect,
  fetchViaEgressProxy,
  fetchMetadata,
  sanitizeProxyError,
  shouldRetryViaProxy,
} from "../content/upstream-fetch.js";

test("timeouts curtos: player_api 15s, get.php 45s (não 180s)", () => {
  assert.equal(PLAYER_API_TIMEOUT_MS, 15_000);
  assert.equal(GET_PHP_TIMEOUT_MS, 45_000);
});

test("isMetadataUrl só aceita player_api.php e get.php", () => {
  assert.equal(isMetadataUrl("http://painel.example.test/player_api.php?username=u&password=p"), true);
  assert.equal(isMetadataUrl("https://painel.example.test:8080/get.php?username=u&password=p&type=m3u_plus"), true);
  assert.equal(isMetadataUrl("http://painel.example.test/live/u/p/1.ts"), false);
  assert.equal(isMetadataUrl("http://painel.example.test/movie/u/p/9.mp4"), false);
  assert.equal(isMetadataUrl("http://painel.example.test/series/u/p/3.mp4"), false);
  assert.equal(isMetadataUrl("not a url"), false);
});

test("isNetworkFailure cobre DNS, TLS, conexão e abort", () => {
  assert.equal(isNetworkFailure(Object.assign(new TypeError("fetch failed"), { cause: { code: "ENOTFOUND" } })), true);
  assert.equal(isNetworkFailure(Object.assign(new TypeError("fetch failed"), { cause: { code: "EAI_AGAIN" } })), true);
  assert.equal(isNetworkFailure(Object.assign(new TypeError("fetch failed"), { cause: { code: "ECONNREFUSED" } })), true);
  assert.equal(isNetworkFailure(Object.assign(new TypeError("fetch failed"), { cause: { code: "UND_ERR_CONNECT_TIMEOUT" } })), true);
  assert.equal(isNetworkFailure(Object.assign(new TypeError("fetch failed"), { cause: { code: "ERR_TLS_CERT_ALTNAME_INVALID" } })), true);
  assert.equal(isNetworkFailure(Object.assign(new Error("aborted"), { name: "AbortError" })), true);
  assert.equal(isNetworkFailure(new Error("upstream_404")), false);
  assert.equal(isNetworkFailure(new Error("Unexpected token <")), false);
});

test("fetchDirect aborta no timeout curto (não espera o provedor pendurado)", async () => {
  const fetcher = () => new Promise<Response>(() => {});
  const t0 = Date.now();
  await assert.rejects(
    () => fetchDirect("http://painel.example.test/player_api.php", { timeoutMs: 80, fetcher }),
    (e: any) => e?.name === "AbortError" || /abort/i.test(String(e?.message)),
  );
  const ms = Date.now() - t0;
  assert.ok(ms >= 70 && ms < 1000, `timeout levou ${ms}ms`);
});

test("proxy de egress recusa URL de vídeo e não chama o curl", async () => {
  let called = false;
  await assert.rejects(
    () =>
      fetchViaEgressProxy("http://painel.example.test/live/u/p/1.ts", {
        timeoutMs: 1000,
        proxyUrl: "http://proxy.test:1",
        curl: async () => {
          called = true;
          return { stdout: "" };
        },
      }),
    (e: any) => e?.message === "egress_proxy_metadata_only",
  );
  assert.equal(called, false);
});

test("403 na player_api tenta o proxy e devolve o JSON de metadados", async () => {
  const fetcher = async () => new Response("forbidden", { status: 403 });
  const curl = async (args: string[]) => {
    assert.ok(args.some((a) => a.includes("player_api.php")));
    assert.ok(!args.some((a) => /\/(live|movie|series)\//.test(a)));
    return { stdout: "{\"user_info\":{\"status\":\"Active\"}}\n__HUGO_HTTP__:200" };
  };
  const r = await fetchMetadata("http://painel.example.test/player_api.php?username=u&password=p", {
    timeoutMs: 1000,
    fetcher,
    curl,
    proxyUrl: "http://proxy.test:1",
  });
  assert.equal(r.status, 200);
  const body: any = await r.json();
  assert.equal(body.user_info.status, "Active");
});

test("erro do proxy não contém a URL nem a senha do proxy", () => {
  const prev = process.env.XTREAM_EGRESS_PROXY;
  process.env.XTREAM_EGRESS_PROXY = "http://user:s3cret@proxy.test:1234";
  try {
    const out = sanitizeProxyError("curl failed: http://user:s3cret@proxy.test:1234 timed out");
    assert.equal(out.includes("s3cret"), false);
    assert.equal(out.includes("proxy.test:1234"), false);
    assert.equal(out.includes("[proxy]"), true);
  } finally {
    if (prev === undefined) delete process.env.XTREAM_EGRESS_PROXY;
    else process.env.XTREAM_EGRESS_PROXY = prev;
  }
});

test("shouldRetryViaProxy: 403 e WAF, não 404/401", () => {
  assert.equal(shouldRetryViaProxy(403), true);
  assert.equal(shouldRetryViaProxy(522), true);
  assert.equal(shouldRetryViaProxy(404), false);
  assert.equal(shouldRetryViaProxy(401), false);
  assert.equal(shouldRetryViaProxy(200), false);
});
