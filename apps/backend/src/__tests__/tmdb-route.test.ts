import { test } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import express from "express";
import { createTmdbRouter, tmdbAuthMode } from "../routes-tmdb.js";

async function serve(mode: "strict" | "compat", anonPerMinute = 60) {
  const calls: string[] = [];
  const app = express();
  app.use(
    "/tmdb",
    createTmdbRouter({
      authenticate: (id, key) => id === "OK" && key === "k",
      mode: () => mode,
      anonPerMinute,
      search: (async (t: string, q: string) => { calls.push(`s:${t}:${q}`); return { results: [] }; }) as any,
      details: (async (t: string, id: string) => { calls.push(`d:${t}:${id}`); return { id }; }) as any,
      similar: (async (t: string, id: string) => { calls.push(`m:${t}:${id}`); return { results: [] }; }) as any,
    }),
  );
  const server = app.listen(0);
  await new Promise((r) => server.once("listening", r));
  const base = `http://127.0.0.1:${(server.address() as AddressInfo).port}/tmdb`;
  return { server, base, calls };
}

test("tmdb: modo padrão é compat; só 'strict' liga o modo estrito", () => {
  assert.equal(tmdbAuthMode(undefined), "compat");
  assert.equal(tmdbAuthMode("STRICT"), "strict");
  assert.equal(tmdbAuthMode("off"), "compat");
});

test("tmdb: com cabeçalhos exige aparelho ativo; inválido = 401", async () => {
  const { server, base, calls } = await serve("compat");
  try {
    const h = (id: string, key: string) => ({ headers: { "x-device-id": id, "x-device-key": key } });
    assert.equal((await fetch(`${base}/search?q=Matrix`, h("OK", "k"))).status, 200);
    assert.equal((await fetch(`${base}/search?q=Matrix`, h("OK", "errada"))).status, 401);
    assert.equal((await fetch(`${base}/details/movie/603`, h("NO", "k"))).status, 401);
    assert.deepEqual(calls, ["s:movie:Matrix"]);
  } finally {
    server.close();
  }
});

test("tmdb: estrito recusa sem cabeçalhos; compat atende app antigo com limite por IP", async () => {
  const strict = await serve("strict");
  try {
    assert.equal((await fetch(`${strict.base}/search?q=x`)).status, 401);
    assert.equal(strict.calls.length, 0);
  } finally {
    strict.server.close();
  }
  const compat = await serve("compat", 2);
  try {
    assert.equal((await fetch(`${compat.base}/search?q=x`)).status, 200);
    assert.equal((await fetch(`${compat.base}/similar/movie/1`)).status, 200);
    assert.equal((await fetch(`${compat.base}/search?q=x`)).status, 429);
  } finally {
    compat.server.close();
  }
});

test("tmdb: id precisa ser numérico (nada de caminho injetado na URL do TMDB)", async () => {
  const { server, base, calls } = await serve("strict");
  try {
    const h = { headers: { "x-device-id": "OK", "x-device-key": "k" } };
    assert.equal((await fetch(`${base}/details/movie/603%3Fapi_key%3Dx`, h)).status, 400);
    assert.equal((await fetch(`${base}/similar/tv/abc`, h)).status, 400);
    assert.equal((await fetch(`${base}/details/tv/1399`, h)).status, 200);
    assert.deepEqual(calls, ["d:tv:1399"]);
  } finally {
    server.close();
  }
});
