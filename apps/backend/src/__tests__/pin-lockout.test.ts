import { test } from "node:test";
import assert from "node:assert/strict";
import { createPinLockout, hashPin } from "../routes-playlists.js";

test("5 erros seguidos travam a playlist por 60 s; acerto zera", () => {
  let t = 1_000_000;
  const L = createPinLockout(5, 60_000, () => t);
  const { salt, hash } = hashPin("1234");
  const p = { id: "p1", pinHash: hash, pinSalt: salt };
  for (let i = 0; i < 4; i++) assert.equal(L.check("0000", p), "bad");
  assert.equal(L.check("1234", p), "ok", "acerto antes do limite libera e zera");
  for (let i = 0; i < 5; i++) assert.equal(L.check("0000", p), "bad");
  assert.equal(L.check("1234", p), "locked", "travada mesmo com o PIN certo");
  assert.equal(L.retryAfterSec("p1"), 60);
  t += 60_001;
  assert.equal(L.check("0000", p), "bad", "depois do prazo volta a contar do zero");
  assert.equal(L.check("1234", p), "ok");
  assert.equal(L.check(undefined, { id: "x" }), "ok", "playlist sem PIN");
});
