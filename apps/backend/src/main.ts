import "dotenv/config";
import express, { type NextFunction, type Request, type Response } from "express";
import helmet from "helmet";
import cors from "cors";
import rateLimit from "express-rate-limit";
import { z } from "zod";
import { randomBytes, randomUUID, scryptSync, timingSafeEqual } from "node:crypto";
import { promises as fs } from "node:fs";
import path from "node:path";
import { createTmdbRouter } from "./routes-tmdb.js";
import { createTransferRouter, type TransferRecord } from "./routes-transfer.js";
import { downloadLatest, channelsRouter, setChannelsAccess, setVersionConfig, catalogFor, seriesInfoFor } from "./routes-channels.js";
import { isRegisteredUrl } from "./playlist-access.js";
import { createPlaylistRouter, type StoredPlaylist } from "./routes-playlists.js";
import { parseKey, encryptPlaylists, decryptPlaylistsInPlace } from "./playlist-crypto.js";
import { playPerksAllowed } from "./play-integrity.js";
import { createEpgRouter } from "./routes-epg.js";
import { createAdminRouter } from "./routes-admin.js";
import type { PlaylistResolver } from "./routes-catalog.js";
import { canonicalDeviceId, isAppDeviceId } from "./device-id.js";
import { clientVersionCode, normalizeConfig, updateRequired, type AppConfig } from "./app-config.js";
import { createSubtitlesRouter } from "./subtitles.js";
import { searchTmdb } from "./tmdb.js";
import { createSecurity, ensureSecurityStore, clientIpFromReq, type SecurityStore } from "./security.js";
import { backfillExisting, decideTrial, isPlayStoreBuild, ipCapsForClient, newDeviceTrial, webPendingTrial, resolvePendingTrial, trialDaysForBuild, type TrialFlag, type TrialLedger, type TrialPendingReason, type TrialPolicy } from "./trial-ledger.js";
import { PAID_PLANS, PLAN_LABELS, PLAN_PRICES, planExpiry, renewalBase, type PaidPlan } from "./plans.js";
import { revokeRefundedOrder } from "./refunds.js";
import Stripe from "stripe";
import { createVpnAdminRouter, createVpnRouter, createVpnStore } from "./vpn.js";
import { createMsxRouter } from "./routes-msx.js";
import { createResellerAdminRouter, createResellerRouter, ensureResellerStore, type ActivatedBy, type ResellerStore } from "./resellers.js";

const PORT = Number(process.env.PORT ?? 8080);
const DATA_FILE = path.resolve(process.env.DATA_FILE ?? "./data/db.json");
const TRIAL_DAYS = Number(process.env.TRIAL_DAYS ?? 7);
const ADMIN_TOKEN = process.env.ADMIN_TOKEN ?? "";
const INFINITEPAY_HANDLE = (process.env.INFINITEPAY_HANDLE ?? "").replace(/^\$/, "").trim();
const PUBLIC_WEB_URL = (process.env.PUBLIC_WEB_URL ?? "https://hugo.streamflixvip.online").replace(/\/+$/, "");
// configs WireGuard por país (fora do git e do db.json; pasta 700, arquivos 600)
const VPN_DIR = path.resolve(process.env.VPN_DIR ?? path.join(path.dirname(DATA_FILE), "vpn"));
const vpnStore = createVpnStore(VPN_DIR);
const PUBLIC_API_URL = (process.env.PUBLIC_API_URL ?? "https://api-hugo.streamflixvip.online").replace(/\/+$/, "");
/** Stripe (2ª opção de pagamento, cartão internacional). Sem as chaves, o Stripe fica indisponível e o InfinitePay segue sozinho. */
const STRIPE_SECRET_KEY = (process.env.STRIPE_SECRET_KEY ?? "").trim();
const STRIPE_WEBHOOK_SECRET = (process.env.STRIPE_WEBHOOK_SECRET ?? "").trim();
const stripe = STRIPE_SECRET_KEY ? new Stripe(STRIPE_SECRET_KEY) : null;

type LicenseType = "trial" | "premium" | "expired";
type LicensePlan = "trial" | PaidPlan;

interface Device {
  deviceId: string;
  keyHash: string;
  keySalt: string;
  platform: string;
  appVersion: string;
  license: {
    type: LicenseType;
    plan?: LicensePlan;
    expiresAt: string | null;
    paymentProvider?: string;
    transactionNsu?: string;
  };
  createdAt: string;
  lastSeenAt: string;
  blockedAt?: string;
  blockedReason?: string;
  revokedAt?: string;
  revokedReason?: string;
  /** transferência de aparelho (licença + playlists) */
  transferredTo?: string;
  transferredFrom?: string;
  transferredAt?: string;
  /** hash do ANDROID_ID (teste grátis 1x por aparelho) */
  androidIdHash?: string;
  /** teste liberado sem conferir o ANDROID_ID (revisar) */
  trialFlag?: TrialFlag;
  /** teste recusado: este aparelho já usou o teste com outro Device ID */
  trialDenied?: { reason: "trial_already_used"; firstDeviceId: string; at: string };
  /** aparelho novo em app antigo: teste espera o app atualizado mandar o ANDROID_ID */
  /** update_required = app antigo sem ANDROID_ID; app_first_use = criado pelo site, teste só no 1º uso do app */
  trialPending?: TrialPendingReason;
  /** IP e navegador/app que criaram o aparelho (para o painel e limite por IP) */
  createdIp?: string;
  createdUa?: string;
  /** último IP visto no registro */
  lastIp?: string;
  /** IP que recebeu o teste grátis (limite 1 teste por IP em 24 h) */
  trialIp?: string;
  trialAt?: string;
  /** ativado por um revendedor (último que ativou/renovou) */
  activatedBy?: ActivatedBy;
}

interface Db {
  devices: Record<string, Device>;
  playlists: StoredPlaylist[];
  orders: PaymentOrder[];
  transfers?: TransferRecord[];
  /** hash do ANDROID_ID → primeiro aparelho que usou o teste grátis */
  trialLedger?: TrialLedger;
  /** versão mínima obrigatória etc. (admin) */
  config?: AppConfig;
  /** alertas de segurança e IPs banidos */
  security?: SecurityStore;
}

type FullDb = Db & Partial<ResellerStore>;

type PaymentPlan = PaidPlan;
type PaymentStatus = "pending" | "paid" | "canceled" | "refunded" | "failed";

interface PaymentOrder {
  orderNsu: string;
  deviceId: string;
  plan: PaymentPlan;
  amount: number;
  status: PaymentStatus;
  provider?: "infinitepay" | "stripe";
  checkoutUrl?: string;
  transactionNsu?: string;
  slug?: string;
  createdAt: string;
  paidAt?: string;
}

let db: FullDb = { devices: {}, playlists: [], orders: [] };
/** chave das URLs de playlist em repouso (AES-256-GCM); ausente = grava em claro como antes */
const PLAYLIST_KEY = parseKey(process.env.PLAYLIST_ENC_KEY);
if (!PLAYLIST_KEY) console.warn("[db] PLAYLIST_ENC_KEY ausente: URLs de playlist ficam em claro no db.json");
let writeChain: Promise<void> = Promise.resolve();

async function loadDb(): Promise<void> {
  try {
    db = JSON.parse(await fs.readFile(DATA_FILE, "utf8")) as Db;
    db.devices ??= {};
    db.playlists ??= [];
    db.orders ??= [];
    db.trialLedger ??= {};
    ensureResellerStore(db);
    db.config = normalizeConfig(db.config, process.env.MIN_VERSION_CODE);
    const enc = decryptPlaylistsInPlace(db.playlists as unknown as Record<string, unknown>[], PLAYLIST_KEY);
    if (enc.failed) console.error(`[db] ${enc.failed} URL(s) de playlist não decifraram (chave errada/ausente) — mantidas como estão`);
    // migração única: legado em claro → cifrado já na subida
    if (PLAYLIST_KEY && enc.plain > 0) {
      console.log(`[db] cifrando ${enc.plain} URL(s) de playlist legadas`);
      await persist().catch((e) => console.error("[db] migração de URLs falhou:", (e as Error).message));
    }
  } catch {
    await fs.mkdir(path.dirname(DATA_FILE), { recursive: true });
    ensureResellerStore(db);
    await persist();
  }
}

function persist(): Promise<void> {
  writeChain = writeChain.then(async () => {
    const tmp = `${DATA_FILE}.tmp`;
    const out = { ...db, playlists: encryptPlaylists(db.playlists, PLAYLIST_KEY) };
    await fs.writeFile(tmp, JSON.stringify(out, null, 2), { mode: 0o600 });
    await fs.rename(tmp, DATA_FILE);
  });
  return writeChain;
}

function hashKey(key: string): { salt: string; hash: string } {
  const salt = randomBytes(16).toString("hex");
  const hash = scryptSync(key, salt, 32).toString("hex");
  return { salt, hash };
}

function verifyKey(key: string, device: Device): boolean {
  try {
    const a = Buffer.from(scryptSync(key, device.keySalt, 32).toString("hex"), "hex");
    const b = Buffer.from(device.keyHash, "hex");
    return a.length === b.length && timingSafeEqual(a, b);
  } catch {
    return false;
  }
}

function findDeviceRaw(id: string): Device | undefined {
  const raw = id.trim();
  return (
    db.devices[raw] ||
    db.devices[raw.toUpperCase()] ||
    db.devices[raw.toLowerCase()] ||
    Object.values(db.devices).find((d) => d.deviceId.toUpperCase() === raw.toUpperCase())
  );
}

/** Aparelho pelo ID já corrigido (O→0, espaços, minúsculas); se não houver, pelo ID como foi digitado. */
function findDevice(id: string): Device | undefined {
  const canon = canonicalDeviceId(id);
  return db.devices[canon] || Object.values(db.devices).find((d) => d.deviceId.toUpperCase() === canon) || findDeviceRaw(id);
}

/** Candidatos para login: primeiro o ID corrigido, depois o digitado (cadastros antigos com erro de digitação). */
function deviceCandidates(id: string): Device[] {
  const out: Device[] = [];
  for (const d of [findDevice(id), findDeviceRaw(id)]) if (d && !out.includes(d)) out.push(d);
  return out;
}

function keyMatches(key: string, device: Device): boolean {
  const k = key.trim();
  return verifyKey(k, device) || verifyKey(k.toUpperCase(), device) || verifyKey(k.toLowerCase(), device);
}

function authDevice(id: string | undefined, key: string | undefined): Device | null {
  if (!id || !key) return null;
  return deviceCandidates(id).find((d) => !d.blockedAt && keyMatches(key, d)) ?? null;
}

function hasActiveLicense(device: Device): boolean {
  if (device.blockedAt || device.license.type === "expired") return false;
  if (!device.license.expiresAt) return true;
  return new Date(device.license.expiresAt).getTime() >= Date.now();
}

const registerSchema = z.object({
  deviceId: z.string().min(4).max(128).refine((value) => !/^\d+$/.test(value.trim()), "Device ID não pode ser apenas numérico")
    .refine((value) => !/[<>"'`\\]/.test(value), "Device ID com caractere inválido"),
  // sem caracteres de HTML/aspas (o ID aparece no painel admin)
  // (nenhum aparelho cadastrado usa esses caracteres)
  deviceKey: z.string().min(4).max(64),
  platform: z.string().max(64),
  appVersion: z.string().max(32).optional(),
  /** package name, se o app mandar (com.hugoplayer.app vs com.hugo.player.play) */
  packageName: z.string().max(128).optional(),
  /** Settings.Secure.ANDROID_ID (null quando o aparelho não tem) */
  androidId: z.string().max(128).nullable().optional(),
  /** Play Integrity (só a build da Play; ver play-integrity.ts). Ignorado com PLAY_INTEGRITY=off. */
  integrityToken: z.string().max(8192).optional(),
});

const app = express();
app.disable("x-powered-by");
app.set("trust proxy", 1);
// IPs bloqueados (abuso). BLOCKED_IPS no .env, separado por vírgula.
const BLOCKED_IPS = new Set((process.env.BLOCKED_IPS ?? "").split(",").map((x) => x.trim()).filter(Boolean));
// IPs que nunca são banidos automaticamente (dono, servidor). SECURITY_ALLOW_IPS no .env.
const SECURITY_ALLOW_IPS = new Set(["127.0.0.1", "::1", ...(process.env.SECURITY_ALLOW_IPS ?? "").split(",").map((x) => x.trim()).filter(Boolean)]);
const security = createSecurity({ store: () => ensureSecurityStore(db), persist: () => persist(), adminToken: ADMIN_TOKEN, allowIps: SECURITY_ALLOW_IPS });
// nginx manda para cá as respostas 429 (limit_req) e 403 (deny) para virar alerta — só aceita do próprio servidor
app.all("/__nginx-alert", (req, res) => {
  const peer = (req.socket.remoteAddress ?? "").replace(/^::ffff:/, "");
  if (peer !== "127.0.0.1" && peer !== "::1") return res.status(404).json({ error: "not_found" });
  const kind = req.header("x-alert-kind") === "blocked" ? "blocked_ip" : "rate_429";
  security.record(kind, (req.header("x-real-ip") ?? "").trim(), { path: req.header("x-original-uri") ?? "", ua: req.header("user-agent") ?? "" });
  res.status(kind === "blocked_ip" ? 403 : 429).json({ error: kind === "blocked_ip" ? "forbidden" : "too_many_requests" });
});
app.use(security.middleware(BLOCKED_IPS, clientIp));
app.use(helmet());
app.use(cors({ origin: true }));
// guarda o corpo cru da requisição: o webhook do Stripe precisa dele para verificar a assinatura
app.use(express.json({ limit: "32kb", verify: (req, _res, buf) => { (req as any).rawBody = buf; } }));
app.use("/channels/from-m3u", express.text({ type: ["text/*", "application/octet-stream", "text/plain"], limit: "100mb" }));
app.use(rateLimit({ windowMs: 60_000, limit: 200 }));

// TMDB: aparelho + licença ativa quando o app manda os cabeçalhos; apps antigos sem cabeçalho só no modo compat (TMDB_AUTH)
app.use("/tmdb", createTmdbRouter({ authenticate: (id, key) => { const d = authDevice(id, key); return Boolean(d && hasActiveLicense(d)); } }));
// /channels e /channels/series-episodes: playlistId + aparelho (novo) ou ?url= cadastrada (apps antigos)
setChannelsAccess({
  authenticate: (id, key) => authDevice(id, key)?.deviceId ?? null,
  playlists: () => db.playlists,
});
setVersionConfig(() => ({ minVersionCode: minVersionCode() }));
app.use("/channels", channelsRouter);
// link fixo do APK mais novo (o site usa hugo.streamflixvip.online/baixar → aqui)
app.get(["/download", "/baixar", "/apk"], downloadLatest);
app.use(
  "/subtitles",
  requireCurrentApp,
  createSubtitlesRouter({
    apiKey: process.env.OPENSUBTITLES_API_KEY || undefined,
    username: process.env.OPENSUBTITLES_USERNAME || undefined,
    password: process.env.OPENSUBTITLES_PASSWORD || undefined,
    cacheDir: path.join(path.dirname(DATA_FILE), "subs-cache"),
    tmdbSearch: async (kind, query) => ((await searchTmdb(kind, query)) as any)?.results ?? [],
    authenticate: (id, key) => {
      const d = authDevice(id, key);
      return Boolean(d && hasActiveLicense(d));
    },
  }),
);
const resellerDeps = {
  store: () => ensureResellerStore(db),
  persist,
  findDevice: (id: string) => findDevice(id),
  verifyDevice: (id: string, key: string) => authDevice(id, key),
  adminToken: ADMIN_TOKEN,
  publicWebUrl: PUBLIC_WEB_URL,
  publicApiUrl: PUBLIC_API_URL,
  createCheckout: INFINITEPAY_HANDLE ? infinitePayLink : undefined,
  confirmPayment: infinitePayCheck,
};
app.use("/reseller", createResellerRouter(resellerDeps));
app.use("/admin/resellers", createResellerAdminRouter({ ...resellerDeps, allDevices: () => Object.values(db.devices) }));
app.use("/admin/vpn", createVpnAdminRouter({ store: vpnStore, adminToken: ADMIN_TOKEN }));
// app: config WireGuard do país, só para aparelho com licença ou teste ativo
app.use("/vpn", createVpnRouter({
  store: vpnStore,
  adminToken: ADMIN_TOKEN,
  authorize: (id, key) => {
    const d = authDevice(id, key);
    return d ? { deviceId: d.deviceId, status: hasActiveLicense(d) ? "ok" : "inactive" } : null;
  },
}));
app.get("/admin/security", (req, res) => {
  if (!security.validAdmin(req)) return res.status(401).json({ error: "admin_unauthorized" });
  res.json({ ...security.summary(), yourIp: clientIp(req) });
});
app.post("/admin/security/unban", (req, res) => {
  if (!security.validAdmin(req)) return res.status(401).json({ error: "admin_unauthorized" });
  const ip = String(req.body?.ip ?? "").trim();
  res.json({ ok: security.unban(ip), ip });
});
app.post("/admin/security/ban", (req, res) => {
  if (!security.validAdmin(req)) return res.status(401).json({ error: "admin_unauthorized" });
  const ip = String(req.body?.ip ?? "").trim();
  if (!/^[0-9a-fA-F:.]{3,45}$/.test(ip)) return res.status(400).json({ error: "invalid_ip" });
  if (security.wouldSelfBan(ip, clientIp(req))) return res.status(400).json({ error: "self_ban" });
  const b = security.ban(ip, String(req.body?.reason ?? "manual").slice(0, 120), false);
  res.json({ ok: Boolean(b), ban: b, ...(b ? {} : { reason: "ip_na_lista_segura" }) });
});
app.use("/admin", createAdminRouter({
  devices: () => db.devices,
  persist,
  adminToken: ADMIN_TOKEN,
  playlistNames: (deviceId) => db.playlists.filter((p) => p.deviceId.toUpperCase() === deviceId.toUpperCase()).map((p) => p.name),
  playlistCount: (deviceId) => db.playlists.filter((p) => p.deviceId.toUpperCase() === deviceId.toUpperCase()).length,
  resetDeviceKey: (deviceId) => {
    const key = Object.keys(db.devices).find((k) => db.devices[k].deviceId.toUpperCase() === deviceId.toUpperCase());
    if (!key) return null;
    const deviceKey = randomBytes(6).toString("base64url").slice(0, 8);
    const hashed = hashKey(deviceKey);
    db.devices[key].keySalt = hashed.salt;
    db.devices[key].keyHash = hashed.hash;
    return deviceKey;
  },
  deleteDevice: (deviceId) => {
    const key = Object.keys(db.devices).find((k) => db.devices[k].deviceId.toUpperCase() === deviceId.toUpperCase());
    if (key) delete db.devices[key];
  },
  getConfig: () => db.config ?? normalizeConfig(undefined),
  setMinVersionCode: (min) => {
    db.config = { ...(db.config ?? normalizeConfig(undefined)), minVersionCode: min, updatedAt: new Date().toISOString() };
    return db.config;
  },
}));

app.get("/health", (_req, res) => {
  res.json({ status: "ok", time: new Date().toISOString() });
});

app.post("/devices/register", async (req, res) => {
  const parsed = registerSchema.safeParse(req.body);
  if (!parsed.success) return res.status(400).json({ error: "validation_error", details: parsed.error.flatten() });
  const deviceId = parsed.data.deviceId.trim();
  const deviceKey = parsed.data.deviceKey.trim();
  const platform = parsed.data.platform;
  const appVersion = parsed.data.appVersion;
  // vantagens da Play (teste maior, sem limite por IP): com PLAY_INTEGRITY=enforce só com veredito bom do Google;
  // sem isso o cadastro segue as regras do sideload (nunca é recusado por isso). off = como antes.
  const claimsPlay = isPlayStoreBuild(appVersion, parsed.data.packageName);
  const playOk = await playPerksAllowed(claimsPlay, parsed.data.integrityToken, deviceId);
  const packageName = playOk ? parsed.data.packageName : claimsPlay ? undefined : parsed.data.packageName;
  const perksVersion = playOk || !claimsPlay ? appVersion : appVersion?.replace(/-play.*$/i, "");
  const days = trialDaysForBuild(perksVersion, packageName, TRIAL_DAYS);
  const now = new Date();
  const ip = clientIp(req);
  const storeKey = canonicalDeviceId(deviceId);
  const candidates = deviceCandidates(deviceId);
  const existing = candidates.find((d) => verifyKey(deviceKey, d) || verifyKey(deviceKey.toUpperCase(), d)) ?? candidates[0];
  if (existing) {
    if (verifyKey(deviceKey, existing) || verifyKey(deviceKey.toUpperCase(), existing)) {
      existing.lastSeenAt = now.toISOString();
      existing.platform = platform;
      if (appVersion) existing.appVersion = appVersion;
      // app atualizado: decide o teste pendente (se havia) ou só anota o ANDROID_ID (a licença não muda)
      existing.lastIp = ip;
      const wasPending = Boolean(existing.trialPending);
      if (!resolvePendingTrial(existing, parsed.data.androidId, db.trialLedger ??= {}, now, trialDaysForBuild(perksVersion ?? (claimsPlay && !playOk ? existing.appVersion?.replace(/-play.*$/i, "") : existing.appVersion), packageName, TRIAL_DAYS), trialPolicy(platform, ip, now, existing, perksVersion ?? (claimsPlay && !playOk ? "" : undefined), packageName))) {
        backfillExisting(existing, parsed.data.androidId, db.trialLedger, now);
      }
      if (wasPending && !existing.trialPending) markTrialIp(existing, ip, now);
      db.devices[existing.deviceId.toUpperCase()] = existing;
      await persist();
      return res.json({ registered: true, created: false, deviceId: existing.deviceId, ...trialInfo(existing) });
    }
    // Um ID existente não pode trocar de Key só porque recebeu uma Key diferente.
    // A troca após reinstalação deve passar pelo fluxo explícito de recuperação.
    return res.status(409).json({ error: "device_key_mismatch", message: "Este Device ID já está registrado. Use a recuperação para trocar de aparelho." });
  }
  // pelo site só entra Device ID no formato do app (AA:BB:CC:DD:EE:FF): evita criar aparelho fantasma por erro de digitação
  if (platform === "web" && !isAppDeviceId(storeKey)) {
    return res.status(400).json({ error: "invalid_device_id", message: "Device ID inválido. Copie exatamente como aparece no app (ex.: F6:55:39:4F:0B:0C — use 0 zero, não a letra O)." });
  }
  const { salt, hash } = hashKey(deviceKey);
  let decision = decideTrial(parsed.data.androidId, db.trialLedger ??= {});
  // Fase de teste da Play: build nova ganha o teste UMA vez por aparelho, mesmo que o aparelho já tenha usado
  // teste antes (site / Play antiga). Registro separado em db.playTrialLedger. Reverter quando a Play estiver no ar.
  const playLedger: Record<string, { deviceId: string; at: string }> = ((db as any).playTrialLedger ??= {});
  if (platform !== "web" && decision.kind === "denied" && isPlayStoreBuild(perksVersion, packageName) && !playLedger[decision.hash]) {
    playLedger[decision.hash] = { deviceId: storeKey, at: now.toISOString() };
    decision = { kind: "granted", hash: decision.hash };
  } else if (platform !== "web" && decision.kind === "granted" && isPlayStoreBuild(perksVersion, packageName)) {
    playLedger[decision.hash] ??= { deviceId: storeKey, at: now.toISOString() };
  }
  // criado pelo site: sem teste grátis. O teste nasce no primeiro uso do app (com a trava por ANDROID_ID).
  // app sem ANDROID_ID / app antigo / IP no limite: teste pendente (o admin pode liberar)
  const webPending = platform === "web";
  const trial = webPending
    ? { ...webPendingTrial(now), androidIdHash: undefined, trialFlag: undefined, trialDenied: undefined }
    : newDeviceTrial(decision, storeKey, now, days, db.trialLedger, trialPolicy(platform, ip, now, undefined, perksVersion, packageName));
  const device: Device = {
    deviceId: storeKey,
    keyHash: hash,
    keySalt: salt,
    platform,
    appVersion: appVersion ?? "",
    license: trial.license as Device["license"],
    ...(trial.androidIdHash ? { androidIdHash: trial.androidIdHash } : {}),
    ...(trial.trialFlag ? { trialFlag: trial.trialFlag } : {}),
    ...(trial.trialDenied ? { trialDenied: trial.trialDenied } : {}),
    ...(webPending ? { trialPending: "app_first_use" as const } : trial.trialPending ? { trialPending: trial.trialPending } : {}),
    createdIp: ip,
    createdUa: (req.header("user-agent") ?? "").slice(0, 200),
    lastIp: ip,
    createdAt: now.toISOString(),
    lastSeenAt: now.toISOString(),
  };
  markTrialIp(device, ip, now);
  db.devices[storeKey] = device;
  // mesmo IP criando 3+ aparelhos em 10 min → alerta (e conta para o banimento automático)
  if (ip && Object.values(db.devices).filter((d) => d.createdIp === ip && now.getTime() - new Date(d.createdAt).getTime() <= 10 * 60 * 1000).length >= 3) {
    security.record("device_burst", ip, { path: "/devices/register", ua: req.header("user-agent") ?? "" });
  }
  await persist();
  res.status(201).json({ registered: true, created: true, deviceId: device.deviceId, ...trialInfo(device) });
});

/** "denied" = este aparelho já usou o teste grátis (só enquanto não houver plano pago). */
function trialInfo(device: Device): { trial: "granted" | "denied" | "pending" | "none"; reason?: string } {
  if (device.license.type === "premium") return { trial: "none" };
  if (device.trialPending && !hasActiveLicense(device)) return { trial: "pending", reason: device.trialPending };
  // recusado só enquanto não houver licença ativa (pago, transferida ou teste dado pelo admin)
  if (device.trialDenied && !hasActiveLicense(device)) return { trial: "denied", reason: device.trialDenied.reason };
  return { trial: device.license.type === "trial" ? "granted" : "none" };
}

function clientIp(req: Request): string {
  return clientIpFromReq(req);
}

/** Plataformas sem ANDROID_ID: o teste é liberado sem ele (com o limite por IP). */
const NO_ANDROID_ID_PLATFORMS = new Set(["samsung-tv", "lg-tv", "smarttv-web"]);
const IP_WINDOW_MS = 24 * 3600 * 1000;

/** Limite por IP em 24 h: até 3 aparelhos novos e 1 teste grátis. Acima disso o teste fica pendente.
 *  Só a build nova da Play (com.hugoplayer.app, versionName >= 0.5.69-play) fica isenta do limite de IP.
 *  A build antiga (com.hugo.player.play, 0.5.64-play) continua no limite.
 *  App Tizen Samsung (platform samsung-tv + versão 1.x.y ou pacote HugoPlyQNS.HugoPlayer): teto de 5/5, não ilimitado.
 *  Só reivindicar platform=samsung-tv não basta (um script não ganha testes ilimitados). */
function trialPolicy(platform: string, ip: string, now: Date, self?: Device, appVersion?: string, packageName?: string): TrialPolicy {
  const allowUnverified = NO_ANDROID_ID_PLATFORMS.has(platform);
  const ver = appVersion ?? self?.appVersion;
  if (isPlayStoreBuild(ver, packageName)) {
    return { allowUnverified, ipLimited: false };
  }
  const caps = ipCapsForClient(platform, ver, packageName);
  const since = now.getTime() - IP_WINDOW_MS;
  let devices = 0, trials = 0;
  if (ip) {
    for (const d of Object.values(db.devices)) {
      if (d === self) continue;
      if (d.createdIp === ip && new Date(d.createdAt).getTime() >= since) devices++;
      if (d.trialIp === ip && d.trialAt && new Date(d.trialAt).getTime() >= since) trials++;
    }
  }
  return { allowUnverified, ipLimited: devices >= caps.maxDevices || trials >= caps.maxTrials };
}

function markTrialIp(device: Device, ip: string, now: Date) {
  if (device.license.type === "trial" && !device.trialIp) { device.trialIp = ip; device.trialAt = now.toISOString(); }
}

function minVersionCode(): number {
  return db.config?.minVersionCode ?? 0;
}

/** App abaixo da versão mínima (inclusive apps antigos sem cabeçalho de versão) → 426, precisa atualizar. */
function requireCurrentApp(req: Request, res: Response, next: NextFunction) {
  const min = minVersionCode();
  const v = clientVersionCode(req.header("x-hugo-version-code"), req.header("user-agent"), req.header("origin") || req.header("referer"));
  if (updateRequired(v, min)) {
    return res.status(426).json({ error: "update_required", minVersionCode: min, message: "Atualize o Hugo Player para continuar." });
  }
  next();
}

function requireDevice(req: Request, res: Response, next: NextFunction) {
  const device = authDevice(req.header("x-device-id"), req.header("x-device-key"));
  if (!device) return res.status(401).json({ error: "invalid_credentials" });
  (req as any).device = device;
  next();
}

const paymentPlanSchema = z.object({ plan: z.enum(PAID_PLANS), provider: z.enum(["infinitepay", "stripe"]).optional() });
const paymentPrices: Record<PaymentPlan, number> = PLAN_PRICES;

/** Confere direto com a InfinitePay se o pedido foi pago e com o valor certo (não confia só no webhook). */
async function infinitePayCheck(o: { orderNsu: string; amount: number; transactionNsu: string; slug: string }): Promise<boolean> {
  if (!INFINITEPAY_HANDLE || !o.transactionNsu || !o.slug) return false;
  const response = await fetch("https://api.checkout.infinitepay.io/payment_check", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ handle: INFINITEPAY_HANDLE, order_nsu: o.orderNsu, transaction_nsu: o.transactionNsu, slug: o.slug }),
  });
  if (!response.ok) return false;
  const checked = await response.json() as { paid?: boolean; amount?: number; paid_amount?: number };
  return checked.paid === true && Number(checked.amount ?? checked.paid_amount) === o.amount;
}

async function confirmInfinitePayPayment(order: PaymentOrder, body: Record<string, any>): Promise<boolean> {
  return infinitePayCheck({
    orderNsu: order.orderNsu,
    amount: order.amount,
    transactionNsu: String(body.transaction_nsu ?? "").trim(),
    slug: String(body.slug ?? body.invoice_slug ?? "").trim(),
  });
}

/** Cria o link de pagamento da InfinitePay (Pix ou cartão). */
async function infinitePayLink(o: { orderNsu: string; amount: number; description: string; redirectUrl: string; webhookUrl: string }): Promise<string> {
  const response = await fetch("https://api.checkout.infinitepay.io/links", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      handle: INFINITEPAY_HANDLE,
      order_nsu: o.orderNsu,
      items: [{ quantity: 1, price: o.amount, description: o.description }],
      redirect_url: o.redirectUrl,
      webhook_url: o.webhookUrl,
      options: { single_payment: true, payment_methods_enabled: ["credit_card", "pix"] },
    }),
  });
  const data = await response.json() as Record<string, any>;
  const url = data.url ?? data.checkout_url ?? data.checkoutUrl;
  if (!response.ok || typeof url !== "string") throw new Error("checkout_create_failed");
  return url;
}



/** Cria uma Stripe Checkout Session (pagamento único, BRL) e devolve a URL para o usuário pagar. */
async function stripeCheckoutSession(o: { orderNsu: string; deviceId: string; plan: PaymentPlan; amount: number; description: string; redirectUrl: string }): Promise<string> {
  if (!stripe) throw new Error("stripe_not_configured");
  const session = await stripe.checkout.sessions.create({
    mode: "payment",
    currency: "brl",
    line_items: [{ quantity: 1, price_data: { currency: "brl", unit_amount: o.amount, product_data: { name: o.description } } }],
    metadata: { orderNsu: o.orderNsu, deviceId: o.deviceId, plan: o.plan },
    success_url: o.redirectUrl,
    cancel_url: `${PUBLIC_WEB_URL}/?payment=cancelled&order_nsu=${encodeURIComponent(o.orderNsu)}`,
  });
  if (!session.url) throw new Error("checkout_create_failed");
  return session.url;
}


async function settleOrder(order: PaymentOrder, body: Record<string, any>, provider: "infinitepay" | "stripe" = "infinitepay"): Promise<void> {
  const device = db.devices[order.deviceId];
  if (!device) throw new Error("device_not_found");
  const now = new Date();
  // renovação soma a partir do vencimento atual (se ainda válido); semestral 180 dias, anual 365, vitalício sem vencimento
  const expiresAt = planExpiry(order.plan, renewalBase(device.license, now.getTime()));
  device.license = {
    type: "premium",
    plan: order.plan,
    expiresAt,
    paymentProvider: provider,
    transactionNsu: String(body.transaction_nsu ?? body.transactionNsu ?? "").trim(),
  };
  delete device.revokedAt;
  delete device.revokedReason;
  order.status = "paid";
  order.transactionNsu = device.license.transactionNsu;
  order.slug = String(body.slug ?? body.invoice_slug ?? "").trim();
  order.paidAt = now.toISOString();
}

app.post("/payments/checkout", requireDevice, async (req, res) => {
  const parsed = paymentPlanSchema.safeParse(req.body);
  if (!parsed.success) return res.status(400).json({ error: "validation_error" });
  const provider = parsed.data.provider ?? "infinitepay";
  if (provider === "stripe" && !stripe) return res.status(503).json({ error: "stripe_not_configured" });
  if (provider === "infinitepay" && !INFINITEPAY_HANDLE) return res.status(503).json({ error: "payment_not_configured" });
  const device = (req as any).device as Device;
  const order: PaymentOrder = {
    orderNsu: `hugo-${randomUUID()}`,
    deviceId: device.deviceId,
    plan: parsed.data.plan,
    amount: paymentPrices[parsed.data.plan],
    status: "pending",
    provider,
    createdAt: new Date().toISOString(),
  };
  db.orders.push(order);
  await persist();
  try {
    const redirectUrl = `${PUBLIC_WEB_URL}/?payment=complete&order_nsu=${encodeURIComponent(order.orderNsu)}`;
    const checkoutUrl = provider === "stripe"
      ? await stripeCheckoutSession({
          orderNsu: order.orderNsu,
          deviceId: device.deviceId,
          plan: order.plan,
          amount: order.amount,
          description: PLAN_LABELS[order.plan],
          redirectUrl,
        })
      : await infinitePayLink({
          orderNsu: order.orderNsu,
          amount: order.amount,
          description: PLAN_LABELS[order.plan],
          redirectUrl,
          webhookUrl: `${PUBLIC_API_URL}/payments/infinitepay/webhook`,
        });
    order.checkoutUrl = checkoutUrl;
    await persist();
    res.json({ ok: true, orderNsu: order.orderNsu, plan: order.plan, amount: order.amount, provider, checkoutUrl });
  } catch {
    order.status = "failed";
    await persist();
    res.status(502).json({ error: "checkout_create_failed" });
  }
});

app.get("/payments/orders/:orderNsu", requireDevice, (req, res) => {
  const device = (req as any).device as Device;
  const order = db.orders.find((item) => item.orderNsu === req.params.orderNsu && item.deviceId === device.deviceId);
  if (!order) return res.status(404).json({ error: "order_not_found" });
  res.json({ order });
});

app.post("/payments/infinitepay/webhook", async (req, res) => {
  const body = (req.body ?? {}) as Record<string, any>;
  const orderNsu = String(body.order_nsu ?? "").trim();
  const order = db.orders.find((item) => item.orderNsu === orderNsu);
  if (!order) return res.status(404).json({ error: "order_not_found" });
  const event = String(body.event ?? body.status ?? "paid").toLowerCase();
  // estorno de pedido JÁ pago: tira a licença (antes só marcava o pedido e o aparelho continuava premium)
  if (["refunded", "chargeback", "chargedback"].includes(event)) {
    if (order.status === "paid") {
      const dev = revokeRefundedOrder(db.devices, order, Date.now());
      console.log(`order refund ${order.orderNsu}: license revoked on ${dev ?? "-"}`);
    }
    if (order.status !== "refunded") { order.status = "refunded"; await persist(); }
    return res.sendStatus(200);
  }
  if (order.status === "paid") return res.sendStatus(200);
  if (["canceled", "cancelled", "payment_failed", "failed"].includes(event)) {
    order.status = event === "canceled" || event === "cancelled" ? "canceled" : "failed";
    await persist();
    return res.sendStatus(200);
  }
  try {
    if (!(await confirmInfinitePayPayment(order, body))) return res.status(400).json({ error: "payment_not_confirmed" });
    await settleOrder(order, body);
    await persist();
    return res.sendStatus(200);
  } catch {
    return res.status(500).json({ error: "payment_processing_failed" });
  }
});

app.post("/payments/stripe/webhook", async (req, res) => {
  if (!stripe || !STRIPE_WEBHOOK_SECRET) return res.sendStatus(503);
  const signature = req.header("stripe-signature") ?? "";
  const rawBody = (req as any).rawBody as Buffer | undefined;
  let event: Stripe.Event;
  try {
    if (!rawBody) throw new Error("missing_raw_body");
    event = stripe.webhooks.constructEvent(rawBody, signature, STRIPE_WEBHOOK_SECRET);
  } catch {
    return res.status(400).json({ error: "invalid_signature" });
  }
  // estorno: revoga a licença do pedido já pago
  if (event.type === "charge.refunded") {
    const charge = event.data.object as Stripe.Charge;
    const piId = typeof charge.payment_intent === "string" ? charge.payment_intent : "";
    const order = db.orders.find((item) => item.provider === "stripe" && item.transactionNsu === piId);
    if (order && order.status === "paid") {
      const dev = revokeRefundedOrder(db.devices, order, Date.now());
      console.log(`stripe order refund ${order.orderNsu}: license revoked on ${dev ?? "-"}`);
    }
    if (order && order.status !== "refunded") { order.status = "refunded"; await persist(); }
    return res.sendStatus(200);
  }
  if (event.type !== "checkout.session.completed") return res.sendStatus(200);
  const session = event.data.object as Stripe.Checkout.Session;
  const orderNsu = String(session.metadata?.orderNsu ?? "").trim();
  const order = db.orders.find((item) => item.orderNsu === orderNsu);
  if (!order) return res.status(404).json({ error: "order_not_found" });
  if (order.status === "paid") return res.sendStatus(200);
  if (session.payment_status !== "paid") return res.status(400).json({ error: "payment_not_confirmed" });
  if (Number(session.amount_total ?? 0) !== order.amount) return res.status(400).json({ error: "payment_not_confirmed" });
  try {
    const piId = typeof session.payment_intent === "string" ? session.payment_intent : "";
    await settleOrder(order, { transactionNsu: piId }, "stripe");
    await persist();
    return res.sendStatus(200);
  } catch {
    return res.status(500).json({ error: "payment_processing_failed" });
  }
});

// A ativação não pode ser feita pelo próprio usuário apenas com o par Device ID + Key.
// Pagamentos/webhooks e testes administrativos usam /admin, protegido por ADMIN_TOKEN.
app.post("/devices/activate", (_req, res) => res.status(410).json({ error: "payment_required", message: "A ativação é feita pelo checkout ou pelo painel administrativo." }));

app.get("/devices/status", requireDevice, (req, res) => {
  const device = (req as any).device as Device;
  const expiresAt = device.license.expiresAt ? new Date(device.license.expiresAt) : null;
  const expired = expiresAt !== null && expiresAt.getTime() < Date.now();
  const active = !expired && device.license.type !== "expired";
  res.json({
    deviceId: device.deviceId,
    platform: device.platform,
    license: {
      type: expired ? "expired" : device.license.type,
      plan: device.license.plan ?? (device.license.type === "premium" ? "annual" : "trial"),
      active,
      expiresAt: device.license.expiresAt,
      paymentProvider: device.license.paymentProvider,
      transactionNsu: device.license.transactionNsu,
      ...(trialInfo(device).trial === "denied" ? { trialDenied: true, reason: "trial_already_used" } : {}),
      ...(trialInfo(device).trial === "pending" ? { trialPending: device.trialPending } : {}),
    },
    playlists: db.playlists.filter((p) => p.deviceId.toUpperCase() === device.deviceId.toUpperCase()).length,
    createdAt: device.createdAt,
    lastSeenAt: device.lastSeenAt,
  });
});

// Transferir playlists do aparelho antigo para o novo (as duas Keys precisam conferir).
app.use(
  "/devices",
  createTransferRouter({
    playlists: () => db.playlists,
    persist,
    verify: (id, key) => authDevice(id, key)?.deviceId ?? null,
    licenses: {
      get: (id) => findDevice(id)?.license,
      set: (id, license) => {
        const d = findDevice(id);
        if (!d) return;
        d.license = license;
        if (license.type !== "expired") { delete d.revokedAt; delete d.revokedReason; }
      },
      record: (rec) => {
        const f = findDevice(rec.from), t = findDevice(rec.to);
        if (f) { f.transferredTo = rec.to; f.transferredAt = rec.at; }
        if (t) { t.transferredFrom = rec.from; t.transferredAt = rec.at; }
        db.transfers = [...(db.transfers ?? []), rec].slice(-500);
      },
    },
  }),
);

app.use(
  "/playlists",
  requireCurrentApp,
  createPlaylistRouter({
    playlists: () => db.playlists,
    setPlaylists: (next) => {
      db.playlists = next;
    },
    persist,
    authenticate: (id, key) => {
      const device = authDevice(id, key);
      return device && hasActiveLicense(device) ? device.deviceId : null;
    },
    vpnCountryFor: (url) => vpnStore.countryForUrl(url),
  }),
);

const resolvePlaylist: PlaylistResolver = (req) => {
  const device = authDevice(req.header("x-device-id"), req.header("x-device-key"));
  if (device && !hasActiveLicense(device)) return "unauthorized";
  const playlistId = String(req.query.playlistId || "");
  if (playlistId && device) {
    const p = db.playlists.find(
      (x) => x.id === playlistId && x.deviceId.toUpperCase() === device.deviceId.toUpperCase(),
    );
    if (!p) return "unauthorized";
    return { type: p.type, url: p.url, ...(p.epgUrl ? { epgUrl: p.epgUrl } : {}) };
  }
  const url = String(req.query.url || "");
  // link na URL (rota antiga): só de playlist cadastrada
  if (url) return isRegisteredUrl(url, db.playlists) ? { type: (req.query.type as "m3u" | "xtream") || "m3u", url } : "unauthorized";
  return null;
};
app.use("/epg", createEpgRouter(resolvePlaylist));

// Media Station X (TVs Samsung/LG): só menus em JSON; o vídeo toca direto do provedor na TV (nunca pelo servidor)
app.use("/msx", createMsxRouter({
  publicApiUrl: PUBLIC_API_URL,
  publicWebUrl: PUBLIC_WEB_URL,
  sessionFile: path.join(path.dirname(DATA_FILE), "msx-sessions.json"),
  verifyDevice: (id, key) => {
    const d = authDevice(id, key);
    return d ? { deviceId: d.deviceId } : null;
  },
  deviceInfo: (id) => {
    const d = findDevice(id);
    if (!d) return null;
    return { deviceId: d.deviceId, keyHash: d.keyHash, active: hasActiveLicense(d), blocked: Boolean(d.blockedAt), expiresAt: d.license.expiresAt, plan: d.license.plan ?? d.license.type };
  },
  playlists: () => db.playlists,
  catalog: (url) => catalogFor(url),
  seriesInfo: (url, sid) => seriesInfoFor(url, sid),
  vpnCountryFor: (url) => vpnStore.countryForUrl(url),
  clientIp,
}));

app.use((_req, res) => res.status(404).json({ error: "not_found" }));

await loadDb();
await vpnStore.load().catch((e) => console.warn(`vpn: não carregou as configs (${(e as Error).message})`));
app.listen(PORT, () => console.log(`Hugo Player API on port ${PORT}`));
