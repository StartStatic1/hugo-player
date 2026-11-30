import { test } from "node:test";
import assert from "node:assert/strict";
import {
  PLAYER_API_TIMEOUT_MS,
  GET_PHP_TIMEOUT_MS,
  isMetadataUrl,
  isNetworkFailure,
  fetchDirect,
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
