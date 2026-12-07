import crypto from "crypto";

/**
 * Criptografia em repouso das URLs de playlist no db.json (AES-256-GCM).
 * Só a gravação/leitura do arquivo muda: em memória as playlists continuam com a URL em claro.
 * Formato: "enc:v1:" + base64(iv[12] | tag[16] | cifrado). Valores legados (texto puro) continuam
 * sendo lidos e passam a ser gravados cifrados no próximo persist.
 * Chave: PLAYLIST_ENC_KEY (64 hex ou base64 de 32 bytes). Sem chave → grava em claro (como antes) e avisa.
 */
export const ENC_PREFIX = "enc:v1:";
const AAD = Buffer.from("hugo-playlist-v1");
const FIELDS = ["url", "epgUrl"] as const;

export function parseKey(raw: string | undefined): Buffer | null {
  const v = (raw ?? "").trim();
  if (!v) return null;
  if (/^[0-9a-fA-F]{64}$/.test(v)) return Buffer.from(v, "hex");
  const b = Buffer.from(v, "base64");
  if (b.length === 32) return b;
  throw new Error("PLAYLIST_ENC_KEY inválida (use 32 bytes em hex ou base64)");
}

export function isEncrypted(v: unknown): boolean {
  return typeof v === "string" && v.startsWith(ENC_PREFIX);
}

export function encryptValue(plain: string, key: Buffer): string {
  if (isEncrypted(plain)) return plain;
  const iv = crypto.randomBytes(12);
  const c = crypto.createCipheriv("aes-256-gcm", key, iv);
  c.setAAD(AAD);
  const ct = Buffer.concat([c.update(plain, "utf8"), c.final()]);
  return ENC_PREFIX + Buffer.concat([iv, c.getAuthTag(), ct]).toString("base64");
}

export function decryptValue(v: string, key: Buffer): string {
  if (!isEncrypted(v)) return v; // legado em claro
  const buf = Buffer.from(v.slice(ENC_PREFIX.length), "base64");
  const d = crypto.createDecipheriv("aes-256-gcm", key, buf.subarray(0, 12));
  d.setAAD(AAD);
  d.setAuthTag(buf.subarray(12, 28));
  return Buffer.concat([d.update(buf.subarray(28)), d.final()]).toString("utf8");
}

type Row = Record<string, unknown>;

/** Para gravar: cópia das playlists com url/epgUrl cifrados (sem chave devolve como está). */
export function encryptPlaylists<T extends object>(list: T[], key: Buffer | null): T[] {
  if (!key) return list;
  return list.map((p) => {
    const out = { ...p } as Row;
    for (const f of FIELDS) if (typeof out[f] === "string" && out[f]) out[f] = encryptValue(out[f] as string, key);
    return out as unknown as T;
  });
}

/**
 * Ao carregar: decifra no próprio array. Valor que não decifra (chave errada/ausente) fica como está
 * (nunca se perde dado; o arquivo é regravado igual) e é contado em `failed`.
 */
export function decryptPlaylistsInPlace(list: Row[], key: Buffer | null): { encrypted: number; plain: number; failed: number } {
  const r = { encrypted: 0, plain: 0, failed: 0 };
  for (const p of list) {
    for (const f of FIELDS) {
      const v = p[f];
      if (typeof v !== "string" || !v) continue;
      if (!isEncrypted(v)) { if (f === "url") r.plain++; continue; }
      if (f === "url") r.encrypted++;
      if (!key) { r.failed++; continue; }
      try { p[f] = decryptValue(v, key); } catch { r.failed++; }
    }
  }
  return r;
}
