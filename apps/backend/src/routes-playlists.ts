import { Router, type NextFunction, type Request, type Response } from "express";
import rateLimit from "express-rate-limit";
import { z } from "zod";
import { randomBytes, randomUUID, scryptSync, timingSafeEqual } from "node:crypto";

/**
 * Gerenciamento de playlists por dispositivo (site + app).
 * - CRUD: GET / POST / PATCH /:id / DELETE /:id
 * - PIN opcional por playlist (guardado só como hash scrypt + salt).
 *   Playlists protegidas não expõem a URL na listagem; é preciso
 *   mandar o PIN (header x-playlist-pin ou POST /:id/verify-pin).
 */

export interface StoredPlaylist {
  id: string;
  deviceId: string;
  name: string;
  type: "m3u" | "xtream";
  url: string;
  createdAt: string;
  updatedAt?: string;
  pinHash?: string;
  pinSalt?: string;
  /** Link opcional do EPG (XMLTV .xml/.xml.gz). Vazio = automático (xmltv.php do Xtream / url-tvg). */
  epgUrl?: string;
}

export interface PlaylistDeps {
  /** Lista mutável de playlists (todas as do banco). */
  playlists: () => StoredPlaylist[];
  setPlaylists: (next: StoredPlaylist[]) => void;
  persist: () => Promise<void>;
  /** Autentica pelo par Device ID + Key; retorna o deviceId normalizado ou null. */
  authenticate: (deviceId: string | undefined, deviceKey: string | undefined) => string | null;
  /** País exigido pelo host da fonte (regras do admin); o app liga a VPN WireGuard sozinho. */
  vpnCountryFor?: (url: string) => string | undefined;
  /** Limite de tentativas de PIN por minuto (default 20). */
  pinAttemptsPerMinute?: number;
  /** trava por playlist após erros seguidos de PIN (padrão 5 erros → 60 s) */
  pinMaxFails?: number;
  pinLockMs?: number;
}

export const pinSchema = z.string().trim().regex(/^\d{4,8}$/, "PIN deve ter de 4 a 8 dígitos");

export function hashPin(pin: string, salt = randomBytes(16).toString("hex")) {
  return { salt, hash: scryptSync(pin, salt, 32).toString("hex") };
}

export function checkPin(pin: string | undefined, p: Pick<StoredPlaylist, "pinHash" | "pinSalt">): boolean {
  if (!p.pinHash || !p.pinSalt) return true;
  if (!pin) return false;
  const candidate = scryptSync(String(pin).trim(), p.pinSalt, 32);
  const stored = Buffer.from(p.pinHash, "hex");
  return candidate.length === stored.length && timingSafeEqual(candidate, stored);
}

/**
 * Trava por playlist contra chute de PIN: 5 erros seguidos → 60 s bloqueada (vale para GET com
 * x-playlist-pin, verify-pin, PATCH e DELETE). Acerto zera. Só conta playlists que têm PIN.
 */
export function createPinLockout(maxFails = 5, lockMs = 60_000, now: () => number = Date.now) {
  const state = new Map<string, { fails: number; until: number }>();
  return {
    check(pin: string | undefined, p: Pick<StoredPlaylist, "id" | "pinHash" | "pinSalt">): "ok" | "bad" | "locked" {
      if (!p.pinHash || !p.pinSalt) return "ok";
      const t = now();
      let s = state.get(p.id);
      if (s && s.until > t) return "locked";
      if (s && s.until) s = { fails: 0, until: 0 };
      if (checkPin(pin, p)) { state.delete(p.id); return "ok"; }
      const fails = (s?.fails ?? 0) + 1;
      state.set(p.id, fails >= maxFails ? { fails: 0, until: t + lockMs } : { fails, until: 0 });
      return "bad";
    },
    retryAfterSec(id: string): number {
      const s = state.get(id);
      return s && s.until > now() ? Math.ceil((s.until - now()) / 1000) : 0;
    },
  };
}

const baseFields = {
  name: z.string().trim().min(1).max(80),
  type: z.enum(["m3u", "xtream"]).default("m3u"),
  url: z.string().trim().min(5).max(2000),
  username: z.string().trim().min(1).max(200).optional(),
  password: z.string().trim().min(1).max(200).optional(),
};

/** http(s) com host; "" ou null = sem EPG próprio. */
export const epgUrlSchema = z
  .union([z.string().trim().max(2000), z.null()])
  .transform(v => (v ?? "").trim())
  .refine(v => {
    if (!v) return true;
    try {
      const u = new URL(v);
      return /^https?:$/.test(u.protocol) && Boolean(u.hostname);
    } catch {
      return false;
    }
  }, "Link do EPG deve começar com http:// ou https://");

export const createSchema = z.object({ ...baseFields, pin: pinSchema.optional(), epgUrl: epgUrlSchema.optional() });

export const patchSchema = z
  .object({
    name: baseFields.name.optional(),
    type: baseFields.type.optional(),
    url: baseFields.url.optional(),
    username: baseFields.username,
    password: baseFields.password,
    /** Define/troca o PIN. */
    newPin: pinSchema.optional(),
    /** Remove a proteção por PIN. */
    removePin: z.boolean().optional(),
    /** Link do EPG; "" ou null remove. */
    epgUrl: epgUrlSchema.optional(),
  })
  .refine(v => !(v.newPin && v.removePin), { message: "newPin e removePin são exclusivos" });

/**
 * Conserta erros comuns de digitação no teclado da TV: barras invertidas (http:\\host),
 * "http://" repetido (http://http://host), "http//host" e espaços nas pontas.
 */
export function cleanPlaylistInput(url: string): string {
  let u = url.trim().replace(/\\/g, "/");
  u = u.replace(/^(?:\s*https?:?\/*\s*)+(?=https?:)/i, ""); // fica só o último http(s)
  u = u.replace(/^(https?):?\/*/i, (_m, s) => `${s.toLowerCase()}://`);
  return u;
}

export function buildPlaylistUrl(p: { type?: "m3u" | "xtream"; url: string; username?: string; password?: string }): string {
  p = { ...p, url: cleanPlaylistInput(p.url) };
  if (/^[a-z][a-z0-9+.-]*:\/\//i.test(p.url) && !/^https?:\/\//i.test(p.url)) throw new Error("invalid_protocol");
  const raw = /^https?:\/\//i.test(p.url) ? p.url : `http://${p.url}`;
  const base = new URL(raw); // lança se inválida
  if (!/^https?:$/.test(base.protocol)) throw new Error("invalid_protocol");
  // host precisa ser um domínio (com ponto), IP ou localhost: "http" sozinho é erro de digitação
  if (!/\./.test(base.hostname) && !/^\[.*\]$/.test(base.hostname) && base.hostname !== "localhost") throw new Error("invalid_host");
  if (p.type !== "xtream" || !p.username || !p.password) return raw;
  const u = new URL("/get.php", `${base.protocol}//${base.host}`);
  u.searchParams.set("username", p.username);
  u.searchParams.set("password", p.password);
  u.searchParams.set("type", "m3u_plus");
  u.searchParams.set("output", "m3u8");
  return u.toString();
}

export function basePublicView(p: StoredPlaylist, unlocked: boolean) {
  const isProtected = Boolean(p.pinHash);
  return {
    id: p.id,
    name: p.name,
    type: p.type,
    protected: isProtected,
    url: isProtected && !unlocked ? null : p.url,
    epgUrl: isProtected && !unlocked ? null : p.epgUrl || null,
    createdAt: p.createdAt,
    updatedAt: p.updatedAt ?? p.createdAt,
  };
}

export const publicView = basePublicView;

function pinFrom(req: Request): string | undefined {
  const h = req.header("x-playlist-pin");
  if (h) return h;
  const b = (req.body ?? {}) as Record<string, unknown>;
  return typeof b.pin === "string" ? b.pin : undefined;
}

export function createPlaylistRouter(deps: PlaylistDeps): Router {
  const r = Router();
  const publicView = (p: StoredPlaylist, unlocked: boolean) => {
    const v = basePublicView(p, unlocked);
    const vpnCountry = deps.vpnCountryFor?.(p.url);
    return vpnCountry ? { ...v, vpnCountry } : v;
  };

  const pinLimiter = rateLimit({
    windowMs: 60_000,
    limit: deps.pinAttemptsPerMinute ?? 20,
    standardHeaders: true,
    legacyHeaders: false,
    keyGenerator: req => `${req.ip}|${String(req.header("x-device-id") ?? "").toUpperCase()}`,
    message: { error: "too_many_pin_attempts" },
  });

  const lockout = createPinLockout(deps.pinMaxFails ?? 5, deps.pinLockMs ?? 60_000);
  /** confere o PIN com a trava; responde 403/429 e devolve false quando não pode seguir */
  const pinOk = (req: Request, res: Response, p: StoredPlaylist, missing = "invalid_pin"): boolean => {
    if (!p.pinHash) return checkPin(pinFrom(req), p) || (res.status(403).json({ error: missing }), false);
    const r = lockout.check(pinFrom(req), p);
    if (r === "ok") return true;
    if (r === "locked") {
      const retryAfter = lockout.retryAfterSec(p.id);
      res.setHeader("Retry-After", String(retryAfter));
      res.status(429).json({ error: "too_many_pin_attempts", retryAfter });
    } else res.status(403).json({ error: "invalid_pin" });
    return false;
  };

  function requireDevice(req: Request, res: Response, next: NextFunction) {
    const deviceId = deps.authenticate(req.header("x-device-id"), req.header("x-device-key"));
    if (!deviceId) return res.status(401).json({ error: "invalid_credentials" });
    res.locals.deviceId = deviceId;
    next();
  }

  function findOwned(req: Request, res: Response): StoredPlaylist | null {
    const p = deps.playlists().find(x => x.id === req.params.id && x.deviceId === res.locals.deviceId);
    if (!p) {
      res.status(404).json({ error: "playlist_not_found" });
      return null;
    }
    return p;
  }

  // Android HttpURLConnection não suporta PATCH: aceita POST + X-HTTP-Method-Override.
  r.use((req, _res, next) => {
    const o = String(req.header("x-http-method-override") ?? "").toUpperCase();
    if (req.method === "POST" && (o === "PATCH" || o === "DELETE")) req.method = o;
    next();
  });
  r.use(requireDevice);

  r.get("/", (req, res) => {
    const pin = req.header("x-playlist-pin");
    const items = deps
      .playlists()
      .filter(p => p.deviceId === res.locals.deviceId)
      .map(p => publicView(p, Boolean(pin) && lockout.check(pin, p) === "ok"));
    res.json({ playlists: items });
  });

  r.post("/", async (req, res) => {
    const parsed = createSchema.safeParse(req.body);
    if (!parsed.success) return res.status(400).json({ error: "validation_error", details: parsed.error.flatten() });
    let url: string;
    try {
      url = buildPlaylistUrl(parsed.data);
    } catch {
      return res.status(400).json({ error: "invalid_url" });
    }
    const now = new Date().toISOString();
    const playlist: StoredPlaylist = {
      id: randomUUID(),
      deviceId: res.locals.deviceId,
      name: parsed.data.name,
      type: parsed.data.type,
      url,
      createdAt: now,
      updatedAt: now,
    };
    if (parsed.data.epgUrl) playlist.epgUrl = parsed.data.epgUrl;
    if (parsed.data.pin) {
      const { salt, hash } = hashPin(parsed.data.pin);
      playlist.pinSalt = salt;
      playlist.pinHash = hash;
    }
    deps.setPlaylists([...deps.playlists(), playlist]);
    await deps.persist();
    res.status(201).json({ playlist: publicView(playlist, true) });
  });

  r.post("/:id/verify-pin", pinLimiter, (req, res) => {
    const p = findOwned(req, res);
    if (!p) return;
    if (!p.pinHash) return res.json({ ok: true, playlist: publicView(p, true) });
    if (!pinOk(req, res, p)) return;
    res.json({ ok: true, playlist: publicView(p, true) });
  });

  r.patch("/:id", pinLimiter, async (req, res) => {
    const p = findOwned(req, res);
    if (!p) return;
    if (!pinOk(req, res, p, "pin_required")) return;
    const parsed = patchSchema.safeParse(req.body);
    if (!parsed.success) return res.status(400).json({ error: "validation_error", details: parsed.error.flatten() });
    const v = parsed.data;
    if (v.url !== undefined || v.type !== undefined) {
      try {
        p.url = buildPlaylistUrl({ type: v.type ?? p.type, url: v.url ?? p.url, username: v.username, password: v.password });
      } catch {
        return res.status(400).json({ error: "invalid_url" });
      }
      if (v.type) p.type = v.type;
    }
    if (v.name !== undefined) p.name = v.name;
    if (v.epgUrl !== undefined) {
      if (v.epgUrl) p.epgUrl = v.epgUrl;
      else delete p.epgUrl;
    }
    if (v.removePin) {
      delete p.pinHash;
      delete p.pinSalt;
    } else if (v.newPin) {
      const { salt, hash } = hashPin(v.newPin);
      p.pinSalt = salt;
      p.pinHash = hash;
    }
    p.updatedAt = new Date().toISOString();
    await deps.persist();
    res.json({ playlist: publicView(p, true) });
  });

  r.delete("/:id", pinLimiter, async (req, res) => {
    const p = findOwned(req, res);
    if (!p) return;
    if (!pinOk(req, res, p)) return;
    deps.setPlaylists(deps.playlists().filter(x => x.id !== p.id));
    await deps.persist();
    res.json({ deleted: true, id: p.id });
  });

  return r;
}
