import { test } from "node:test";
import assert from "node:assert/strict";
import crypto from "crypto";
import { parseKey, encryptValue, decryptValue, encryptPlaylists, decryptPlaylistsInPlace, isEncrypted } from "../playlist-crypto.js";

const key = crypto.randomBytes(32);
const url = "http://example.com/get.php?username=u&password=p&type=m3u_plus";

test("round-trip e IV aleatório", () => {
  const a = encryptValue(url, key), b = encryptValue(url, key);
  assert.ok(isEncrypted(a) && !a.includes("password"));
  assert.notEqual(a, b);
  assert.equal(decryptValue(a, key), url);
  assert.equal(encryptValue(a, key), a, "não cifra duas vezes");
});

test("legado em claro é lido como está", () => assert.equal(decryptValue(url, key), url));

test("chave errada ou dado adulterado falha", () => {
  const a = encryptValue(url, key);
  assert.throws(() => decryptValue(a, crypto.randomBytes(32)));
  const t = a.slice(0, -4) + (a.endsWith("AAAA") ? "BBBB" : "AAAA");
  assert.throws(() => decryptValue(t, key));
});

test("parseKey hex/base64/vazia/inválida", () => {
  assert.equal(parseKey(key.toString("hex"))!.equals(key), true);
  assert.equal(parseKey(key.toString("base64"))!.equals(key), true);
  assert.equal(parseKey(""), null);
  assert.throws(() => parseKey("curta"));
});

test("playlists: grava cifrado sem mexer na memória; carrega misto legado+cifrado", () => {
  const mem = [{ id: "1", url, epgUrl: "http://e/x.xml" }, { id: "2", url: "http://b/c.m3u" }];
  const disk = encryptPlaylists(mem, key);
  assert.equal(mem[0].url, url);
  assert.ok(isEncrypted(disk[0].url) && isEncrypted(disk[0].epgUrl) && isEncrypted(disk[1].url));
  const loaded = JSON.parse(JSON.stringify([disk[0], { id: "3", url: "http://legacy/l.m3u" }]));
  const r = decryptPlaylistsInPlace(loaded, key);
  assert.deepEqual(r, { encrypted: 1, plain: 1, failed: 0 });
  assert.equal(loaded[0].url, url);
  assert.equal(loaded[0].epgUrl, "http://e/x.xml");
  assert.equal(loaded[1].url, "http://legacy/l.m3u");
});

test("sem chave: não perde dado cifrado e grava em claro o resto", () => {
  const enc = [{ id: "1", url: encryptValue(url, key) }];
  const r = decryptPlaylistsInPlace(enc, null);
  assert.equal(r.failed, 1);
  assert.ok(isEncrypted(enc[0].url));
  assert.deepEqual(encryptPlaylists([{ url }], null), [{ url }]);
});
