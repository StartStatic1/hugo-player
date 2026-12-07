/**
 * Confere a criptografia das URLs de playlist no db.json SEM imprimir URL nem chave.
 * Uso (na pasta apps/backend, com o .env): npx tsx scripts/playlist-crypto-check.ts [db.json] [backup-em-claro.json]
 * - conta cifradas / em claro / que não decifram
 * - com o backup: confere que cada URL decifrada é igual à original (por id da playlist)
 */
import "dotenv/config";
import fs from "fs";
import { parseKey, decryptPlaylistsInPlace, isEncrypted } from "../src/playlist-crypto.js";

const file = process.argv[2] ?? process.env.DATA_FILE ?? "./data/db.json";
const backup = process.argv[3];
const key = parseKey(process.env.PLAYLIST_ENC_KEY);
const db = JSON.parse(fs.readFileSync(file, "utf8"));
const list: Record<string, any>[] = db.playlists ?? [];
const rawEnc = list.filter((p) => isEncrypted(p.url)).length;
const r = decryptPlaylistsInPlace(list, key);
const badScheme = list.filter((p) => typeof p.url === "string" && !/^https?:\/\//i.test(p.url)).length;
const out: Record<string, unknown> = { key: Boolean(key), playlists: list.length, encrypted: rawEnc, plain: r.plain, failed: r.failed, nonHttpAfterDecrypt: badScheme, devicesWithPlaylists: new Set(list.map((p) => String(p.deviceId).toUpperCase())).size };
if (backup) {
  const old: Record<string, any>[] = JSON.parse(fs.readFileSync(backup, "utf8")).playlists ?? [];
  decryptPlaylistsInPlace(old, key);
  const byId = new Map(old.map((p) => [p.id, p]));
  let same = 0, diff = 0, missing = 0;
  for (const p of list) {
    const o = byId.get(p.id);
    if (!o) { missing++; continue; }
    if (o.url === p.url && (o.epgUrl ?? "") === (p.epgUrl ?? "")) same++; else diff++;
  }
  Object.assign(out, { compared: old.length, same, diff, newSinceBackup: missing });
}
console.log(JSON.stringify(out));
process.exit(r.failed || badScheme ? 1 : 0);
