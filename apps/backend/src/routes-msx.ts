import { Router, type Request, type Response } from "express";
import { createHash } from "node:crypto";
import { promises as fs } from "node:fs";
import path from "node:path";
import { canonicalDeviceId } from "./device-id.js";
import { checkPin } from "./routes-playlists.js";

/**
 * Hugo no Media Station X (MSX), para TVs Samsung (Tizen) e LG (webOS).
 *
 * O MSX só busca JSON aqui (menus, categorias, títulos). O vídeo NUNCA passa pelo servidor:
 * cada item leva a ação `video:{URL}` com o link do próprio provedor, e a TV toca direto.
 *
 * Sessão: o MSX troca {ID} (ID único da instalação do MSX na TV) nas URLs. Depois do login
 * (Device ID + Key do Hugo), o servidor guarda só o hash desse ID → Device ID. Se a Key do
 * aparelho for trocada no painel, a sessão cai sozinha. "Sair" apaga a sessão.
 */

export type MsxLang = "pt" | "en" | "es";

export interface MsxPlaylist {
  id: string;
  deviceId: string;
  name: string;
  type: "m3u" | "xtream";
  url: string;
  pinHash?: string;
  pinSalt?: string;
}

export interface MsxDeviceInfo {
  deviceId: string;
  /** hash da Key guardado no aparelho (só para detectar troca de Key) */
  keyHash: string;
  active: boolean;
  blocked: boolean;
  expiresAt: string | null;
  plan?: string;
}

export interface MsxChannel {
  name: string;
  url: string;
  logo?: string | null;
  group?: string;
  type: string;
  seriesId?: number;
  seriesName?: string;
  season?: number;
  episode?: number;
}

export interface MsxSeriesInfo {
  name: string;
  cover: string | null;
  plot?: string;
  seasons: { season: number; episodes: { name: string; url: string; season: number; episode: number; cover?: string | null }[] }[];
}

export interface MsxDeps {
  publicApiUrl: string;
  publicWebUrl: string;
  /** arquivo das sessões (fora do db.json) */
  sessionFile: string;
  /** Device ID + Key conferem? (mesma checagem do app) */
  verifyDevice: (id: string, key: string) => { deviceId: string } | null;
  deviceInfo: (deviceId: string) => MsxDeviceInfo | null;
  playlists: () => MsxPlaylist[];
  catalog: (playlistUrl: string) => Promise<{ channels: MsxChannel[] }>;
  seriesInfo: (playlistUrl: string, seriesId: number) => Promise<MsxSeriesInfo>;
  /** país de VPN exigido pela fonte, se houver */
  vpnCountryFor?: (url: string) => string | undefined;
  /** tentativas de Key erradas por IP (e por TV) em 15 min (padrão 8) */
  failedLoginsPer15Min?: number;
  clientIp?: (req: Request) => string;
  now?: () => number;
}

const INPUT_PLUGIN = "http://msx.benzac.de/interaction/input.html";
const PAGING_PLUGIN = "http://msx.benzac.de/interaction/paging.html";
const VERSION = "1.0.0";
const PAGE_LIMIT = 48;
const MSX_ID_RE = /^[A-Za-z0-9_.-]{6,128}$/;
const PL_ID_RE = /^[A-Za-z0-9_-]{1,80}$/;
const TYPES = ["live", "movie", "series"] as const;
type Kind = (typeof TYPES)[number];

const T = {
  pt: {
    sources: "Minhas fontes", account: "Conta", login: "Entrar", help: "Como usar", logout: "Sair desta TV",
    live: "TV ao vivo", movies: "Filmes", series: "Séries", search: "Buscar",
    loginHead: "Entre com seu Device ID e Key",
    loginText: "Use o mesmo Device ID e a mesma Key que aparecem no app Hugo Player (celular, TV Box ou Fire TV) ou no site. Primeiro digite o Device ID, depois a Key.",
    typeDevice: "Device ID", deviceHint: "Digite o Device ID (ex.: 4E:35:F3:CD:89:5F) e confirme",
    typeKey: "Key", keyHint: "Digite a Key de 8 caracteres e confirme",
    badLogin: "Device ID ou Key incorretos.", emptyInput: "Digite o Device ID.",
    tooMany: "Muitas tentativas. Espere 15 minutos e tente de novo.",
    welcome: "Pronto! Carregando suas fontes...",
    noPlanHead: "Plano inativo",
    noPlanText: "O plano deste Device ID venceu ou ainda não foi ativado. Compre um plano no site {SITE} e depois abra o Media Station X de novo.",
    noSourcesHead: "Nenhuma fonte cadastrada",
    noSourcesText: "Adicione suas fontes no app Hugo Player ou no site {SITE} (área do cliente, com o mesmo Device ID e Key). Depois abra o Media Station X de novo.",
    helpHead: "Hugo Player no Media Station X",
    helpText: "1. Instale o Hugo Player no celular ou na TV Box para gerar seu Device ID e Key (o teste grátis começa no app).\n2. Adicione suas fontes no app ou no site.\n3. Aqui, entre com o Device ID e a Key.\nAjuda: {SITE}/instalar/media-station-x",
    updateMsx: "Atualize o Media Station X", updateMsxText: "Esta versão do Media Station X é antiga. Atualize o app na loja da TV e abra de novo.",
    loadFail: "Não foi possível carregar esta fonte agora", loadFailText: "O provedor não respondeu. Tente de novo em alguns minutos. Se continuar, a fonte pode funcionar só no app Android.",
    empty: "Nada por aqui", emptyText: "Esta fonte não tem itens nesta seção.",
    vpn: "Esta fonte pede VPN. Na TV sem VPN pode não tocar; use o app Android.",
    pin: "Fonte protegida", pinText: "Esta fonte tem PIN. Digite o PIN para abrir.", typePin: "PIN", pinHint: "Digite o PIN e confirme", badPin: "PIN incorreto.",
    expires: "Vence em", lifetime: "Sem vencimento", device: "Device ID", plan: "Plano", items: "itens", season: "Temporada", episode: "Episódio",
    loggedOut: "Você saiu desta TV.", notFound: "Não encontrado. Volte e abra de novo.", searchHint: "Digite pelo menos 2 letras", results: "resultados",
  },
  en: {
    sources: "My sources", account: "Account", login: "Sign in", help: "How to use", logout: "Sign out of this TV",
    live: "Live TV", movies: "Movies", series: "Series", search: "Search",
    loginHead: "Sign in with your Device ID and Key",
    loginText: "Use the same Device ID and Key shown in the Hugo Player app (phone, TV Box or Fire TV) or on the website. Type the Device ID first, then the Key.",
    typeDevice: "Device ID", deviceHint: "Type the Device ID (e.g. 4E:35:F3:CD:89:5F) and confirm",
    typeKey: "Key", keyHint: "Type the 8-character Key and confirm",
    badLogin: "Wrong Device ID or Key.", emptyInput: "Type the Device ID.",
    tooMany: "Too many attempts. Wait 15 minutes and try again.",
    welcome: "Done! Loading your sources...",
    noPlanHead: "Plan not active",
    noPlanText: "The plan for this Device ID has expired or is not active yet. Buy a plan at {SITE} and open Media Station X again.",
    noSourcesHead: "No sources yet",
    noSourcesText: "Add your sources in the Hugo Player app or at {SITE} (customer area, same Device ID and Key). Then open Media Station X again.",
    helpHead: "Hugo Player on Media Station X",
    helpText: "1. Install Hugo Player on a phone or TV Box to get your Device ID and Key (the free trial starts in the app).\n2. Add your sources in the app or on the website.\n3. Here, sign in with the Device ID and Key.\nHelp: {SITE}/instalar/media-station-x",
    updateMsx: "Update Media Station X", updateMsxText: "This Media Station X version is too old. Update it from the TV store and open it again.",
    loadFail: "Could not load this source right now", loadFailText: "The provider did not answer. Try again in a few minutes. If it keeps failing, this source may only work in the Android app.",
    empty: "Nothing here", emptyText: "This source has no items in this section.",
    vpn: "This source needs a VPN. It may not play on the TV without one; use the Android app.",
    pin: "Protected source", pinText: "This source has a PIN. Type the PIN to open it.", typePin: "PIN", pinHint: "Type the PIN and confirm", badPin: "Wrong PIN.",
    expires: "Expires", lifetime: "No expiry", device: "Device ID", plan: "Plan", items: "items", season: "Season", episode: "Episode",
    loggedOut: "You signed out of this TV.", notFound: "Not found. Go back and open it again.", searchHint: "Type at least 2 letters", results: "results",
  },
  es: {
    sources: "Mis fuentes", account: "Cuenta", login: "Entrar", help: "Cómo usar", logout: "Salir de esta TV",
    live: "TV en vivo", movies: "Películas", series: "Series", search: "Buscar",
    loginHead: "Entra con tu Device ID y Key",
    loginText: "Usa el mismo Device ID y la misma Key que aparecen en la app Hugo Player (celular, TV Box o Fire TV) o en el sitio. Primero escribe el Device ID y luego la Key.",
    typeDevice: "Device ID", deviceHint: "Escribe el Device ID (ej.: 4E:35:F3:CD:89:5F) y confirma",
    typeKey: "Key", keyHint: "Escribe la Key de 8 caracteres y confirma",
    badLogin: "Device ID o Key incorrectos.", emptyInput: "Escribe el Device ID.",
    tooMany: "Demasiados intentos. Espera 15 minutos y vuelve a intentar.",
    welcome: "¡Listo! Cargando tus fuentes...",
    noPlanHead: "Plan inactivo",
    noPlanText: "El plan de este Device ID venció o aún no está activo. Compra un plan en {SITE} y vuelve a abrir Media Station X.",
    noSourcesHead: "Aún no hay fuentes",
    noSourcesText: "Agrega tus fuentes en la app Hugo Player o en {SITE} (área del cliente, con el mismo Device ID y Key). Luego vuelve a abrir Media Station X.",
    helpHead: "Hugo Player en Media Station X",
    helpText: "1. Instala Hugo Player en un celular o TV Box para obtener tu Device ID y Key (la prueba gratis empieza en la app).\n2. Agrega tus fuentes en la app o en el sitio.\n3. Aquí, entra con el Device ID y la Key.\nAyuda: {SITE}/instalar/media-station-x",
    updateMsx: "Actualiza Media Station X", updateMsxText: "Esta versión de Media Station X es antigua. Actualízala en la tienda de la TV y ábrela de nuevo.",
    loadFail: "No se pudo cargar esta fuente ahora", loadFailText: "El proveedor no respondió. Intenta de nuevo en unos minutos. Si sigue fallando, esta fuente puede funcionar solo en la app Android.",
    empty: "Nada por aquí", emptyText: "Esta fuente no tiene elementos en esta sección.",
    vpn: "Esta fuente pide VPN. En la TV sin VPN puede no reproducir; usa la app Android.",
    pin: "Fuente protegida", pinText: "Esta fuente tiene PIN. Escribe el PIN para abrirla.", typePin: "PIN", pinHint: "Escribe el PIN y confirma", badPin: "PIN incorrecto.",
    expires: "Vence el", lifetime: "Sin vencimiento", device: "Device ID", plan: "Plan", items: "elementos", season: "Temporada", episode: "Episodio",
    loggedOut: "Saliste de esta TV.", notFound: "No encontrado. Vuelve y ábrelo de nuevo.", searchHint: "Escribe al menos 2 letras", results: "resultados",
  },
} satisfies Record<MsxLang, Record<string, string>>;
type Dict = (typeof T)["pt"];

export function msxLang(req: Request): MsxLang {
  const q = String(req.query.lang ?? "").toLowerCase();
  if (q === "pt" || q === "en" || q === "es") return q;
  const al = String(req.header("accept-language") ?? "").toLowerCase();
  for (const part of al.split(",")) {
    const code = part.trim().slice(0, 2);
    if (code === "pt" || code === "en" || code === "es") return code;
  }
  return "pt";
}

/** Texto de provedor sem as expressões do MSX ({ico:..}, {txt:..}) e sem | e @ (separadores de ação). */
export function msxText(s: unknown, max = 120): string {
  return String(s ?? "").replace(/[{}]/g, "").replace(/[\u0000-\u001f]/g, " ").trim().slice(0, max);
}
/** Texto que entra dentro de uma ação do plugin de digitação (sem | e @). */
function actionText(s: string): string {
  return s.replace(/[|@{}]/g, " ");
}

export function hashId(s: string): string {
  return createHash("sha256").update(s).digest("hex").slice(0, 32);
}
function keyTag(keyHash: string): string {
  return createHash("sha256").update("msx|" + keyHash).digest("hex").slice(0, 24);
}

/** Link do vídeo para a ação `video:`. LG/webOS não toca .ts ao vivo no player HTML5: usa a mesma URL em .m3u8 (Xtream aceita as duas). */
export function playUrl(url: string, kind: string, platform: string): string {
  const u = String(url ?? "").trim();
  if (kind === "live" && !/tizen/i.test(platform)) {
    const m = u.match(/^(https?:\/\/[^?#]+\/live\/[^/?#]+\/[^/?#]+\/\d+)\.ts(\?.*)?$/i);
    if (m) return `${m[1]}.m3u8${m[2] ?? ""}`;
  }
  return u;
}

interface Session { deviceId: string; tag: string; createdAt: string; lastSeenAt: string }

interface IndexCat { name: string; h: string; items: MsxChannel[]; shows?: Show[] }
interface Show { name: string; logo?: string | null; seriesId?: number; episodes: MsxChannel[] }
type CatalogIndex = Record<Kind, IndexCat[]>;

function shortHash(s: string): string {
  return createHash("sha1").update(s).digest("hex").slice(0, 8);
}

export function buildIndex(channels: MsxChannel[]): CatalogIndex {
  const out: CatalogIndex = { live: [], movie: [], series: [] };
  const maps: Record<Kind, Map<string, IndexCat>> = { live: new Map(), movie: new Map(), series: new Map() };
  for (const c of channels ?? []) {
    const kind = (TYPES as readonly string[]).includes(c.type) ? (c.type as Kind) : null;
    if (!kind || !c.url) continue;
    const g = msxText(c.group || "Geral", 80) || "Geral";
    let cat = maps[kind].get(g);
    if (!cat) {
      cat = { name: g, h: shortHash(g), items: [], ...(kind === "series" ? { shows: [] } : {}) };
      maps[kind].set(g, cat);
      out[kind].push(cat);
    }
    const slim: MsxChannel = { name: msxText(c.name, 120), url: c.url, logo: c.logo || null, type: kind };
    if (kind === "series") {
      if (c.seriesId) {
        cat.shows!.push({ name: slim.name, logo: slim.logo, seriesId: c.seriesId, episodes: [] });
      } else {
        // M3U: cada episódio é uma linha; agrupa pelo nome da série
        const showName = msxText(c.seriesName || c.name, 120);
        let show = cat.shows!.find((s) => s.name === showName && !s.seriesId);
        if (!show) cat.shows!.push((show = { name: showName, logo: slim.logo, episodes: [] }));
        show.episodes.push({ ...slim, season: c.season ?? 1, episode: c.episode ?? show.episodes.length + 1 });
      }
    } else cat.items.push(slim);
  }
  return out;
}

export function createMsxRouter(deps: MsxDeps): Router {
  const r = Router();
  const now = deps.now ?? (() => Date.now());
  const api = deps.publicApiUrl.replace(/\/+$/, "");
  const web = deps.publicWebUrl.replace(/\/+$/, "");
  const site = web.replace(/^https?:\/\//, "");
  const ipOf = deps.clientIp ?? ((req: Request) => (req.ip ?? "").replace(/^::ffff:/, ""));
  const maxFails = deps.failedLoginsPer15Min ?? 8;

  // ---------- sessões (arquivo próprio, só hash do ID do MSX) ----------
  let sessions: Record<string, Session> = {};
  let loaded: Promise<void> | null = null;
  let saveTimer: NodeJS.Timeout | null = null;
  let writeChain: Promise<void> = Promise.resolve();
  function load(): Promise<void> {
    loaded ??= fs.readFile(deps.sessionFile, "utf8").then(
      (txt) => { const j = JSON.parse(txt); if (j && typeof j === "object" && j.sessions) sessions = j.sessions; },
      () => {},
    );
    return loaded;
  }
  function saveNow(): Promise<void> {
    writeChain = writeChain.then(async () => {
      await fs.mkdir(path.dirname(deps.sessionFile), { recursive: true });
      const tmp = `${deps.sessionFile}.tmp`;
      await fs.writeFile(tmp, JSON.stringify({ sessions }), { mode: 0o600 });
      await fs.rename(tmp, deps.sessionFile);
    }).catch((e) => console.warn("msx: não salvou sessões:", (e as Error).message));
    return writeChain;
  }
  function saveSoon() {
    if (saveTimer) return;
    saveTimer = setTimeout(() => { saveTimer = null; void saveNow(); }, 30_000);
    saveTimer.unref?.();
  }

  // ---------- limite de tentativas (Key / PIN) ----------
  const fails = new Map<string, number[]>();
  const WINDOW = 15 * 60_000;
  function failCount(k: string): number {
    const t = now();
    const arr = (fails.get(k) ?? []).filter((x) => t - x < WINDOW);
    if (arr.length) fails.set(k, arr); else fails.delete(k);
    return arr.length;
  }
  function addFail(...keys: string[]) {
    for (const k of keys) fails.set(k, [...(fails.get(k) ?? []), now()]);
    if (fails.size > 20_000) fails.clear();
  }
  const pinUnlocked = new Map<string, number>(); // hash(msxId)|playlistId → até quando

  // ---------- cache do índice do catálogo (memória, 10 min) ----------
  const idxCache = new Map<string, { at: number; idx: CatalogIndex }>();
  const idxInflight = new Map<string, Promise<CatalogIndex>>();
  async function indexFor(url: string): Promise<CatalogIndex> {
    const k = hashId(url);
    const hit = idxCache.get(k);
    if (hit && now() - hit.at < 10 * 60_000) return hit.idx;
    let p = idxInflight.get(k);
    if (!p) {
      p = deps.catalog(url).then((c) => {
        const idx = buildIndex(c.channels);
        idxCache.delete(k);
        idxCache.set(k, { at: now(), idx });
        while (idxCache.size > 6) idxCache.delete(idxCache.keys().next().value!);
        return idx;
      }).finally(() => idxInflight.delete(k));
      idxInflight.set(k, p);
    }
    return p;
  }
  const seriesCache = new Map<string, { at: number; info: MsxSeriesInfo }>();
  async function seriesFor(url: string, sid: number): Promise<MsxSeriesInfo> {
    const k = hashId(url) + "|" + sid;
    const hit = seriesCache.get(k);
    if (hit && now() - hit.at < 10 * 60_000) return hit.info;
    const info = await deps.seriesInfo(url, sid);
    seriesCache.set(k, { at: now(), info });
    while (seriesCache.size > 300) seriesCache.delete(seriesCache.keys().next().value!);
    return info;
  }

  // ---------- helpers de resposta ----------
  function send(res: Response, body: unknown, status = 200) {
    res.setHeader("Cache-Control", "no-store");
    // o MSX roda em outro domínio (msx.benzac.de / app da TV): libera a leitura do JSON
    res.setHeader("Cross-Origin-Resource-Policy", "cross-origin");
    res.status(status).json(body);
  }
  /** resposta de `execute:` (sempre embrulhada em response) */
  function sendAction(res: Response, action: string, status = 200) {
    send(res, { response: { status: 200, text: "OK", message: null, data: { action } } }, status);
  }
  function msxIdOf(req: Request): string | null {
    const id = String(req.query.id ?? "").trim();
    return MSX_ID_RE.test(id) ? id : null;
  }
  const q = (v: string) => encodeURIComponent(v);
  function u(p: string, params: Record<string, string | number | undefined>): string {
    const qs = Object.entries(params).filter(([, v]) => v !== undefined && v !== "").map(([k, v]) => `${k}=${q(String(v))}`).join("&");
    return `${api}/msx/${p}${qs ? "?" + qs : ""}`;
  }
  function fill(s: string) {
    return s.replace(/\{SITE\}/g, site);
  }
  function messagePage(headline: string, text: string, extra: any[] = []) {
    return {
      type: "pages",
      headline,
      pages: [{
        items: [
          { type: "default", layout: "0,0,12,4", color: "msx-glass", headline, text: fill(text), alignment: "left", enumerate: false },
          ...extra,
        ],
      }],
    };
  }
  function platformOf(req: Request) {
    return String(req.query.platform ?? "").slice(0, 40);
  }

  type Ctx = { msxId: string; hid: string; L: Dict; lang: MsxLang; platform: string; session?: Session; device?: MsxDeviceInfo };
  async function ctx(req: Request): Promise<Ctx | null> {
    await load();
    const lang = msxLang(req);
    const msxId = msxIdOf(req);
    if (!msxId) return null;
    const hid = hashId(msxId);
    const c: Ctx = { msxId, hid, L: T[lang], lang, platform: platformOf(req) };
    const s = sessions[hid];
    if (s) {
      const d = deps.deviceInfo(s.deviceId);
      if (!d || d.blocked || keyTag(d.keyHash) !== s.tag) {
        delete sessions[hid];
        saveSoon();
      } else {
        c.session = s;
        c.device = d;
        const t = new Date(now()).toISOString();
        if (now() - new Date(s.lastSeenAt).getTime() > 3600_000) { s.lastSeenAt = t; saveSoon(); }
      }
    }
    return c;
  }
  function common(c: Ctx) {
    return { id: c.msxId, platform: c.platform, lang: c.lang };
  }
  function ownPlaylist(c: Ctx, plId: string): MsxPlaylist | null {
    if (!c.device || !PL_ID_RE.test(plId)) return null;
    return deps.playlists().find((p) => p.id === plId && p.deviceId.toUpperCase() === c.device!.deviceId.toUpperCase()) ?? null;
  }
  function locked(c: Ctx, p: MsxPlaylist): boolean {
    if (!p.pinHash) return false;
    return (pinUnlocked.get(c.hid + "|" + p.id) ?? 0) < now();
  }
  function loginAction(c: Ctx): string {
    const L = c.L;
    const svc = u("login/device.json", { ...common(c) }) + "&input={INPUT}";
    return `content:request:interaction:${svc}|default|en|${actionText(L.typeDevice)}|||${actionText(L.deviceHint)}|4E:35:F3:CD:89:5F@${INPUT_PLUGIN}`;
  }
  function loginContent(c: Ctx) {
    return messagePage(c.L.loginHead, c.L.loginText, [
      { type: "button", layout: "0,4,3,2", icon: "login", label: c.L.login, action: loginAction(c), focus: true },
    ]);
  }
  function helpContent(c: Ctx) {
    return messagePage(c.L.helpHead, c.L.helpText);
  }
  function accountContent(c: Ctx) {
    const d = c.device!;
    const exp = d.expiresAt ? new Date(d.expiresAt).toLocaleDateString(c.lang === "en" ? "en-US" : c.lang === "es" ? "es-ES" : "pt-BR", { timeZone: "America/Sao_Paulo" }) : c.L.lifetime;
    const text = `${c.L.device}: ${d.deviceId}\n${c.L.plan}: ${d.active ? (d.plan ?? "-") : c.L.noPlanHead}\n${c.L.expires}: ${exp}\n\n${site}`;
    return messagePage(c.L.account, text, [
      { type: "button", layout: "0,4,3,2", icon: "logout", label: c.L.logout, action: `execute:${u("logout.json", common(c))}` },
    ]);
  }
  function errorContent(c: Ctx) {
    return messagePage(c.L.loadFail, c.L.loadFailText);
  }

  // ---------- start + menu ----------
  r.get(["/start.json", "/"], (_req, res) => {
    send(res, {
      name: "Hugo Player",
      version: VERSION,
      parameter: `menu:${api}/msx/menu.json?id={ID}&platform={PLATFORM}`,
      welcome: "none",
    });
  });

  r.get("/menu.json", async (req, res) => {
    const lang = msxLang(req);
    const c = await ctx(req);
    const base = { name: "Hugo Player", version: VERSION, headline: "Hugo Player", cache: false, reuse: false, restore: false };
    if (!c) {
      return send(res, { ...base, menu: [{ icon: "system-update", label: T[lang].updateMsx, data: messagePage(T[lang].updateMsx, T[lang].updateMsxText) }] });
    }
    const L = c.L;
    if (!c.device) {
      return send(res, { ...base, menu: [
        { icon: "login", label: L.login, data: loginContent(c), focus: true },
        { icon: "help-outline", label: L.help, data: helpContent(c) },
      ] });
    }
    const account = { icon: "account-circle", label: L.account, data: accountContent(c) };
    if (!c.device.active) {
      return send(res, { ...base, menu: [
        { icon: "shopping-cart", label: L.noPlanHead, data: messagePage(L.noPlanHead, L.noPlanText) },
        account,
      ] });
    }
    const mine = deps.playlists().filter((p) => p.deviceId.toUpperCase() === c.device!.deviceId.toUpperCase());
    const menu: any[] = [{ type: "separator", label: L.sources }];
    if (!mine.length) menu.push({ icon: "add-circle-outline", label: L.noSourcesHead, data: messagePage(L.noSourcesHead, L.noSourcesText) });
    for (const p of mine.slice(0, 40)) {
      menu.push({
        icon: p.pinHash ? "lock" : "video-library",
        label: msxText(p.name, 40) || "Hugo",
        data: u("source.json", { ...common(c), pl: p.id }),
      });
    }
    menu.push({ type: "separator" }, account, { icon: "help-outline", label: L.help, data: helpContent(c) });
    send(res, { ...base, menu });
  });

  // ---------- login ----------
  r.get("/login/device.json", async (req, res) => {
    const c = await ctx(req);
    if (!c) return send(res, { action: "error:" + T[msxLang(req)].updateMsxText });
    const raw = String(req.query.input ?? "").trim();
    if (raw.length < 4 || raw.length > 64 || /[<>"'`\\|@{}]/.test(raw)) return send(res, { action: "warn:" + c.L.emptyInput });
    const deviceId = canonicalDeviceId(raw);
    // não confere se o aparelho existe aqui: o mesmo passo da Key para qualquer ID
    const svc = u("login/key.json", { ...common(c), d: deviceId }) + "&input={INPUT}";
    send(res, { action: `content:request:interaction:${svc}|default|en|${actionText(c.L.typeKey)}|||${actionText(c.L.keyHint)}|G9FVW5VG@${INPUT_PLUGIN}` });
  });

  r.get("/login/key.json", async (req, res) => {
    const c = await ctx(req);
    if (!c) return send(res, { action: "error:" + T[msxLang(req)].updateMsxText });
    const ip = ipOf(req);
    const kIp = "ip|" + ip, kTv = "tv|" + c.hid;
    if (failCount(kIp) >= maxFails || failCount(kTv) >= maxFails) return send(res, { action: "error:" + c.L.tooMany }, 429);
    const deviceId = String(req.query.d ?? "").trim();
    const key = String(req.query.input ?? "").trim();
    const ok = deviceId.length >= 4 && deviceId.length <= 64 && key.length >= 4 && key.length <= 64 ? deps.verifyDevice(deviceId, key) : null;
    const info = ok ? deps.deviceInfo(ok.deviceId) : null;
    if (!ok || !info || info.blocked) {
      addFail(kIp, kTv);
      // mesma resposta para ID inexistente ou Key errada
      return send(res, { action: "error:" + c.L.badLogin });
    }
    const t = new Date(now()).toISOString();
    // uma licença = uma TV no MSX: entrar em outra TV desconecta a anterior
    for (const [k, v] of Object.entries(sessions)) if (v.deviceId.toUpperCase() === info.deviceId.toUpperCase() && k !== c.hid) delete sessions[k];
    sessions[c.hid] = { deviceId: info.deviceId, tag: keyTag(info.keyHash), createdAt: t, lastSeenAt: t };
    await saveNow();
    console.log(`msx: login ok ${info.deviceId}`);
    send(res, { action: "reload" });
  });

  r.all("/logout.json", async (req, res) => {
    const c = await ctx(req);
    if (c && sessions[c.hid]) {
      delete sessions[c.hid];
      for (const k of [...pinUnlocked.keys()]) if (k.startsWith(c.hid + "|")) pinUnlocked.delete(k);
      await saveNow();
    }
    sendAction(res, "reload");
  });

  // ---------- conteúdo ----------
  /** sessão + licença ativa + fonte do próprio aparelho (e PIN liberado) */
  async function guard(req: Request, res: Response, needPin = true): Promise<{ c: Ctx; p: MsxPlaylist } | null> {
    const c = await ctx(req);
    const L = c?.L ?? T[msxLang(req)];
    if (!c) { send(res, messagePage(L.updateMsx, L.updateMsxText)); return null; }
    if (!c.device) { send(res, loginContent(c)); return null; }
    if (!c.device.active) { send(res, messagePage(L.noPlanHead, L.noPlanText)); return null; }
    const p = ownPlaylist(c, String(req.query.pl ?? ""));
    if (!p) { send(res, messagePage(L.notFound, L.notFound)); return null; }
    if (needPin && locked(c, p)) { send(res, pinContent(c, p)); return null; }
    return { c, p };
  }
  function pinContent(c: Ctx, p: MsxPlaylist) {
    const svc = u("pin.json", { ...common(c), pl: p.id }) + "&input={INPUT}";
    return messagePage(c.L.pin, c.L.pinText, [
      { type: "button", layout: "0,4,3,2", icon: "lock-open", label: c.L.typePin, focus: true,
        action: `content:request:interaction:${svc}|secret:4|en|${actionText(c.L.typePin)}|||${actionText(c.L.pinHint)}@${INPUT_PLUGIN}` },
    ]);
  }

  r.get("/pin.json", async (req, res) => {
    const g = await guard(req, res, false);
    if (!g) return;
    const { c, p } = g;
    const kTv = "pin|" + c.hid;
    if (failCount(kTv) >= maxFails || failCount("ip|" + ipOf(req)) >= maxFails) return send(res, { action: "error:" + c.L.tooMany }, 429);
    const pin = String(req.query.input ?? "").trim();
    if (!/^\d{4,8}$/.test(pin) || !checkPin(pin, p)) {
      addFail(kTv);
      return send(res, { action: "error:" + c.L.badPin });
    }
    pinUnlocked.set(c.hid + "|" + p.id, now() + 12 * 3600_000);
    send(res, { action: `content:${u("source.json", { ...common(c), pl: p.id })}` });
  });

  r.get("/source.json", async (req, res) => {
    const g = await guard(req, res);
    if (!g) return;
    const { c, p } = g;
    const L = c.L;
    let idx: CatalogIndex;
    try { idx = await indexFor(p.url); } catch (e) {
      console.warn("msx: fonte não carregou:", (e as any)?.message ?? "erro");
      return send(res, errorContent(c));
    }
    const count = (k: Kind) => idx[k].reduce((n, cat) => n + (k === "series" ? cat.shows!.length : cat.items.length), 0);
    const vpn = deps.vpnCountryFor?.(p.url);
    const sections: [Kind, string, string][] = [["live", L.live, "live-tv"], ["movie", L.movies, "movie"], ["series", L.series, "tv"]];
    const items: any[] = sections.filter(([k]) => count(k) > 0).map(([k, label, icon]) => ({
      icon, label, extensionLabel: `${count(k)}`, action: `content:${u("cats.json", { ...common(c), pl: p.id, k })}`,
    }));
    items.push({
      icon: "search", label: L.search,
      action: `content:request:interaction:${u("search.json", { ...common(c), pl: p.id })}&input={INPUT}|search:2|en|${actionText(L.search)}|||${actionText(L.searchHint)}@${INPUT_PLUGIN}`,
    });
    if (!count("live") && !count("movie") && !count("series")) return send(res, messagePage(L.empty, L.emptyText));
    if (vpn) items.unshift({ icon: "vpn-key", label: "VPN", extensionLabel: "!", action: `info:${L.vpn}` });
    send(res, {
      type: "list",
      headline: msxText(p.name, 60),
      template: { type: "button", layout: "0,0,3,3", color: "msx-glass" },
      items,
    });
  });

  function findCat(idx: CatalogIndex, k: Kind, req: Request): IndexCat | null {
    const i = parseInt(String(req.query.c ?? ""), 10);
    const h = String(req.query.h ?? "");
    const list = idx[k];
    if (Number.isInteger(i) && list[i] && list[i].h === h) return list[i];
    return list.find((x) => x.h === h) ?? null;
  }
  function kindOf(req: Request): Kind | null {
    // "k" e não "t": o MSX acrescenta ?v=versão&t=horário em todo pedido
    const t = String(req.query.k ?? "");
    return (TYPES as readonly string[]).includes(t) ? (t as Kind) : null;
  }

  r.get("/cats.json", async (req, res) => {
    const g = await guard(req, res);
    if (!g) return;
    const { c, p } = g;
    const k = kindOf(req);
    if (!k) return send(res, messagePage(c.L.notFound, c.L.notFound));
    let idx: CatalogIndex;
    try { idx = await indexFor(p.url); } catch { return send(res, errorContent(c)); }
    const cats = idx[k];
    if (!cats.length) return send(res, messagePage(c.L.empty, c.L.emptyText));
    const title = k === "live" ? c.L.live : k === "movie" ? c.L.movies : c.L.series;
    send(res, {
      type: "list",
      headline: `${msxText(p.name, 40)} · ${title}`,
      template: { type: "button", layout: "0,0,4,1", color: "msx-glass" },
      items: cats.slice(0, 1500).map((cat, i) => {
        const n = k === "series" ? cat.shows!.length : cat.items.length;
        const svc = u("items.json", { ...common(c), pl: p.id, k, c: i, h: cat.h }) + "&offset={OFFSET}&limit={LIMIT}";
        return { label: cat.name, extensionLabel: String(n), action: `content:request:interaction:${svc}|${PAGE_LIMIT}@${PAGING_PLUGIN}` };
      }),
    });
  });

  const templates: Record<Kind, any> = {
    live: { type: "separate", layout: "0,0,2,2", color: "msx-glass", imageFiller: "fit", icon: "msx-white-soft:live-tv" },
    movie: { type: "separate", layout: "0,0,2,4", color: "msx-glass", imageFiller: "cover", icon: "msx-white-soft:movie" },
    series: { type: "separate", layout: "0,0,2,4", color: "msx-glass", imageFiller: "cover", icon: "msx-white-soft:tv" },
  };
  function itemFor(c: Ctx, p: MsxPlaylist, k: Kind, x: MsxChannel | Show, cat?: IndexCat, showIdx?: number) {
    const image = x.logo && /^https?:\/\//i.test(String(x.logo)) ? String(x.logo) : undefined;
    if (k === "series") {
      const s = x as Show;
      const action = s.seriesId
        ? `content:${u("series.json", { ...common(c), pl: p.id, sid: s.seriesId })}`
        : `content:${u("show.json", { ...common(c), pl: p.id, h: cat?.h, s: showIdx })}`;
      return { title: s.name, ...(image ? { image } : {}), action };
    }
    const ch = x as MsxChannel;
    return { title: ch.name, ...(image ? { image } : {}), playerLabel: ch.name, action: `video:${playUrl(ch.url, k, c.platform)}` };
  }

  r.get("/items.json", async (req, res) => {
    const g = await guard(req, res);
    if (!g) return;
    const { c, p } = g;
    const k = kindOf(req);
    if (!k) return send(res, messagePage(c.L.notFound, c.L.notFound));
    let idx: CatalogIndex;
    try { idx = await indexFor(p.url); } catch { return send(res, errorContent(c)); }
    const cat = findCat(idx, k, req);
    if (!cat) return send(res, messagePage(c.L.notFound, c.L.notFound));
    const offset = Math.max(0, parseInt(String(req.query.offset ?? "0"), 10) || 0);
    const limit = Math.min(Math.max(parseInt(String(req.query.limit ?? PAGE_LIMIT), 10) || PAGE_LIMIT, 1), 100);
    const list: (MsxChannel | Show)[] = k === "series" ? cat.shows! : cat.items;
    const items = list.slice(offset, offset + limit).map((x, i) => itemFor(c, p, k, x, cat, offset + i));
    send(res, { type: "list", headline: cat.name, template: templates[k], items });
  });

  r.get("/show.json", async (req, res) => {
    const g = await guard(req, res);
    if (!g) return;
    const { c, p } = g;
    let idx: CatalogIndex;
    try { idx = await indexFor(p.url); } catch { return send(res, errorContent(c)); }
    const cat = idx.series.find((x) => x.h === String(req.query.h ?? ""));
    const show = cat?.shows?.[parseInt(String(req.query.s ?? ""), 10)];
    if (!show || !show.episodes.length) return send(res, messagePage(c.L.notFound, c.L.notFound));
    const eps = [...show.episodes].sort((a, b) => (a.season ?? 1) - (b.season ?? 1) || (a.episode ?? 0) - (b.episode ?? 0));
    send(res, episodesContent(c, show.name, eps.map((e) => ({ name: e.name, url: e.url, season: e.season ?? 1, episode: e.episode ?? 0, cover: e.logo }))));
  });

  function episodesContent(c: Ctx, name: string, eps: { name: string; url: string; season: number; episode: number; cover?: string | null }[]) {
    return {
      type: "list",
      headline: msxText(name, 80),
      template: { type: "separate", layout: "0,0,3,2", color: "msx-glass", imageFiller: "cover", icon: "msx-white-soft:play-circle-outline" },
      items: eps.slice(0, 2000).map((e) => {
        const label = `${c.L.season} ${e.season} · ${c.L.episode} ${e.episode}`;
        const image = e.cover && /^https?:\/\//i.test(e.cover) ? e.cover : undefined;
        return {
          title: msxText(e.name, 100),
          titleFooter: label,
          ...(image ? { image } : {}),
          playerLabel: `${msxText(name, 60)} · ${label}`,
          action: `video:${playUrl(e.url, "series", c.platform)}`,
        };
      }),
    };
  }

  r.get("/series.json", async (req, res) => {
    const g = await guard(req, res);
    if (!g) return;
    const { c, p } = g;
    const sid = parseInt(String(req.query.sid ?? ""), 10);
    if (!Number.isInteger(sid) || sid <= 0) return send(res, messagePage(c.L.notFound, c.L.notFound));
    let info: MsxSeriesInfo;
    try { info = await seriesFor(p.url, sid); } catch (e) {
      console.warn("msx: série não carregou:", (e as any)?.message ?? "erro");
      return send(res, errorContent(c));
    }
    const eps = info.seasons.flatMap((s) => s.episodes.map((e) => ({ ...e, season: e.season ?? s.season })));
    if (!eps.length) return send(res, messagePage(c.L.empty, c.L.emptyText));
    send(res, episodesContent(c, info.name || "", eps.map((e) => ({ ...e, cover: e.cover ?? info.cover }))));
  });

  r.get("/search.json", async (req, res) => {
    const g = await guard(req, res);
    if (!g) return;
    const { c, p } = g;
    const term = String(req.query.input ?? "").trim().toLowerCase().slice(0, 60);
    if (term.length < 2) return send(res, { headline: c.L.search, hint: c.L.searchHint, template: templates.movie, items: [] });
    let idx: CatalogIndex;
    try { idx = await indexFor(p.url); } catch { return send(res, errorContent(c)); }
    const out: any[] = [];
    for (const k of TYPES) {
      for (const cat of idx[k]) {
        const list: (MsxChannel | Show)[] = k === "series" ? cat.shows! : cat.items;
        list.forEach((x, i) => {
          if (out.length < 60 && x.name.toLowerCase().includes(term)) out.push({ ...itemFor(c, p, k, x, cat, i), titleFooter: k === "live" ? c.L.live : k === "movie" ? c.L.movies : c.L.series });
        });
      }
    }
    send(res, {
      headline: `${c.L.search}: ${msxText(term, 40)}`,
      hint: `${out.length} ${c.L.results}`,
      template: { ...templates.live, layout: "0,0,2,3", imageFiller: "fit" },
      items: out,
    });
  });

  return r;
}
