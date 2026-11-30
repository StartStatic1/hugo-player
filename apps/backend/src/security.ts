import { timingSafeEqual } from "node:crypto";
import type { NextFunction, Request, Response } from "express";

/**
 * Alertas de atividade suspeita + banimento automático de IP (24 h).
 * - admin_401: token de admin errado em /admin
 * - rate_429: limite de requisições estourado (backend ou nginx)
 * - device_burst: mesmo IP criando >= 3 aparelhos em 10 min
 * - blocked_ip: acesso de IP bloqueado/banido
 * Banimento: >= BAN_THRESHOLD eventos de abuso (admin_401, rate_429, device_burst) em 10 min.
 * Token de admin válido SEMPRE passa (o dono nunca fica trancado); IPs da lista segura nunca são banidos.
 * IPs que autenticaram no painel nos últimos 7 dias (e o IP do próprio pedido) também não podem ser banidos.
 */
export type AlertKind = "admin_401" | "rate_429" | "device_burst" | "blocked_ip";
export interface AlertEvent { kind: AlertKind; ip: string; first: string; last: string; count: number; path?: string; ua?: string }
export interface Ban { ip: string; at: string; until: string; reason: string; auto: boolean }
export interface SecurityStore { events: AlertEvent[]; bans: Record<string, Ban>; recentAdminIps?: Record<string, string> }

export const WINDOW_MS = 10 * 60 * 1000;
export const BAN_MS = 24 * 3600 * 1000;
export const BAN_THRESHOLD = 5;
export const ADMIN_IP_TTL_MS = 7 * 24 * 3600 * 1000;
const MAX_EVENTS = 500;
const ABUSE: AlertKind[] = ["admin_401", "rate_429", "device_burst"];

export interface SecurityDeps {
  store: () => SecurityStore;
  persist: () => void | Promise<void>;
  adminToken: string;
  allowIps: Set<string>;
  now?: () => number;
}

/** Mesma extração do middleware (Express trust proxy + X-Forwarded-For / X-Real-IP). */
export function normalizeIp(ip: string): string {
  return (ip ?? "").trim().replace(/^::ffff:/i, "").toLowerCase();
}

export function clientIpFromReq(req: Request): string {
  return normalizeIp(req.ip ?? "");
}

export function ensureSecurityStore<T extends { security?: SecurityStore }>(db: T): SecurityStore {
  db.security ??= { events: [], bans: {} };
  db.security.events ??= [];
  db.security.bans ??= {};
  db.security.recentAdminIps ??= {};
  return db.security;
}

export function createSecurity(deps: SecurityDeps) {
  const now = () => (deps.now ? deps.now() : Date.now());
  const hits = new Map<string, number[]>(); // ip -> horários de abuso (janela 10 min)
  let saveTimer: NodeJS.Timeout | null = null;
  const save = () => {
    if (saveTimer) return;
    saveTimer = setTimeout(() => { saveTimer = null; void deps.persist(); }, 2000);
    saveTimer.unref?.();
  };

  function recentMap(): Record<string, string> {
    const s = deps.store();
    s.recentAdminIps ??= {};
    return s.recentAdminIps;
  }

  function pruneRecentAdminIps() {
    const rec = recentMap();
    const t = now();
    let changed = false;
    for (const ip of Object.keys(rec)) {
      if (t - new Date(rec[ip]).getTime() > ADMIN_IP_TTL_MS) {
        delete rec[ip];
        changed = true;
      }
    }
    if (changed) save();
  }

  function rememberAdminIp(ip: string) {
    ip = normalizeIp(ip);
    if (!ip) return;
    recentMap()[ip] = new Date(now()).toISOString();
    save();
  }

  function isRecentAdminIp(ip: string): boolean {
    ip = normalizeIp(ip);
    if (!ip) return false;
    pruneRecentAdminIps();
    return Boolean(recentMap()[ip]);
  }

  function wouldSelfBan(ip: string, requesterIp?: string): boolean {
    ip = normalizeIp(ip);
    if (!ip) return false;
    if (requesterIp && ip === normalizeIp(requesterIp)) return true;
    return isRecentAdminIp(ip);
  }

  function validAdmin(req: Request): boolean {
    const t = req.header("x-admin-token");
    if (!deps.adminToken || !t) return false;
    const a = Buffer.from(t), b = Buffer.from(deps.adminToken);
    const ok = a.length === b.length && timingSafeEqual(a, b);
    if (ok) rememberAdminIp(clientIpFromReq(req));
    return ok;
  }

  function isAllowListed(ip: string): boolean {
    ip = normalizeIp(ip);
    if (deps.allowIps.has(ip)) return true;
    for (const a of deps.allowIps) if (normalizeIp(a) === ip) return true;
    return false;
  }

  function banKey(ip: string): string | undefined {
    ip = normalizeIp(ip);
    const s = deps.store();
    if (s.bans[ip]) return ip;
    return Object.keys(s.bans).find((k) => normalizeIp(k) === ip);
  }

  function activeBan(ip: string): Ban | null {
    const s = deps.store();
    const key = banKey(ip);
    if (!key) return null;
    const b = s.bans[key];
    if (new Date(b.until).getTime() <= now()) { delete s.bans[key]; save(); return null; }
    return b;
  }

  function ban(ip: string, reason: string, auto: boolean, ms = BAN_MS): Ban | null {
    ip = normalizeIp(ip);
    if (!ip || isAllowListed(ip) || isRecentAdminIp(ip)) return null;
    const t = now();
    const b: Ban = { ip, at: new Date(t).toISOString(), until: new Date(t + ms).toISOString(), reason, auto };
    deps.store().bans[ip] = b;
    save();
    console.warn(`security: IP banido ${ip} (${reason})`);
    return b;
  }

  function record(kind: AlertKind, ip: string, info: { path?: string; ua?: string } = {}) {
    ip = normalizeIp(ip);
    if (!ip) return;
    const t = now(), iso = new Date(t).toISOString();
    const s = deps.store();
    // agrupa: mesmo IP + tipo dentro de 10 min vira 1 alerta com contagem
    const ev = s.events.find((e) => e.ip === ip && e.kind === kind && t - new Date(e.last).getTime() <= WINDOW_MS);
    if (ev) { ev.count++; ev.last = iso; if (info.path) ev.path = info.path; }
    else {
      s.events.unshift({ kind, ip, first: iso, last: iso, count: 1, ...(info.path ? { path: info.path.slice(0, 80) } : {}), ...(info.ua ? { ua: info.ua.slice(0, 160) } : {}) });
      if (s.events.length > MAX_EVENTS) s.events.length = MAX_EVENTS;
    }
    save();
    if (ABUSE.includes(kind)) {
      const arr = (hits.get(ip) ?? []).filter((x) => t - x <= WINDOW_MS);
      arr.push(t);
      hits.set(ip, arr);
      if (arr.length >= BAN_THRESHOLD && !activeBan(ip)) {
        ban(ip, `automático: ${arr.length} eventos suspeitos em 10 min (${kind})`, true);
        hits.delete(ip);
      }
    }
  }

  /** Bloqueia IP banido/da lista negra — exceto com token de admin válido. Também anota 401/429 de /admin e limites. */
  function middleware(blockedIps: Set<string>, clientIp: (req: Request) => string) {
    return (req: Request, res: Response, next: NextFunction) => {
      const ip = normalizeIp(clientIp(req));
      const admin = validAdmin(req);
      if (!admin && (blockedIps.has(ip) || activeBan(ip))) {
        record("blocked_ip", ip, { path: req.path, ua: req.header("user-agent") ?? "" });
        return res.status(403).json({ error: "forbidden" });
      }
      const path = req.path; // capturado antes dos routers montados reescreverem req.url
      res.on("finish", () => {
        if (res.statusCode === 401 && path.startsWith("/admin")) record("admin_401", ip, { path, ua: req.header("user-agent") ?? "" });
        else if (res.statusCode === 429) record("rate_429", ip, { path, ua: req.header("user-agent") ?? "" });
      });
      next();
    };
  }

  function summary() {
    const s = deps.store(), t = now();
    for (const ip of Object.keys(s.bans)) activeBan(ip);
    pruneRecentAdminIps();
    const day = s.events.filter((e) => t - new Date(e.last).getTime() <= 24 * 3600 * 1000);
    return { alerts: s.events.slice(0, 200), last24h: day.length, bans: Object.values(s.bans), allowIps: [...deps.allowIps], recentAdminIps: Object.keys(recentMap()) };
  }

  function unban(ip: string): boolean {
    const s = deps.store();
    const key = banKey(ip);
    if (!key) return false;
    delete s.bans[key];
    hits.delete(normalizeIp(ip));
    hits.delete(key);
    save();
    return true;
  }

  return { record, middleware, summary, ban, unban, activeBan, validAdmin, isRecentAdminIp, wouldSelfBan, rememberAdminIp };
}
export type Security = ReturnType<typeof createSecurity>;
