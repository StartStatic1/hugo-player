import { test } from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import type { AddressInfo } from "node:net";
import express from "express";
import { createMsxRouter, buildIndex, playUrl, msxText, type MsxDeviceInfo, type MsxPlaylist } from "../routes-msx.js";
import { hashPin } from "../routes-playlists.js";

const API = "https://api.example.test";
const TV = "msxTvId123456";

function setup(opts: { failLimit?: number; catalogFails?: boolean } = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "hugo-msx-"));
  const sessionFile = path.join(dir, "msx-sessions.json");
  const keys: Record<string, string> = { "AA:00:00:00:00:01": "GOODKEY1", "BB:00:00:00:00:02": "EXPKEY22" };
  const devices: Record<string, MsxDeviceInfo> = {
    "AA:00:00:00:00:01": { deviceId: "AA:00:00:00:00:01", keyHash: "h1", active: true, blocked: false, expiresAt: "2027-01-01T00:00:00.000Z", plan: "annual" },
    "BB:00:00:00:00:02": { deviceId: "BB:00:00:00:00:02", keyHash: "h2", active: false, blocked: false, expiresAt: "2025-01-01T00:00:00.000Z", plan: "trial" },
  };
  const pin = hashPin("1234");
  const playlists: MsxPlaylist[] = [
    { id: "p1", deviceId: "AA:00:00:00:00:01", name: "Fonte A", type: "xtream", url: "http://prov.test/get.php?username=u&password=p" },
    { id: "p2", deviceId: "AA:00:00:00:00:01", name: "Com PIN", type: "m3u", url: "http://m3u.test/list.m3u", pinHash: pin.hash, pinSalt: pin.salt },
    { id: "p3", deviceId: "BB:00:00:00:00:02", name: "Outra", type: "m3u", url: "http://m3u.test/other.m3u" },
  ];
  const channels = [
    { name: "Canal {1}", url: "http://prov.test/live/u/p/101.ts", logo: "http://img.test/1.png", group: "Abertos", type: "live" },
    { name: "Canal 2", url: "http://prov.test/live/u/p/102.m3u8", group: "Abertos", type: "live" },
    { name: "Filme X", url: "http://prov.test/movie/u/p/201.mkv", logo: "http://img.test/f.jpg", group: "Ação", type: "movie" },
    { name: "Série Y", url: "xtream://series/301", group: "Drama", type: "series", seriesId: 301 },
    { name: "Show S01E02", url: "http://m3u.test/s1e2.mp4", group: "Séries M3U", type: "series", seriesName: "Show", season: 1, episode: 2 },
    { name: "Show S01E01", url: "http://m3u.test/s1e1.mp4", group: "Séries M3U", type: "series", seriesName: "Show", season: 1, episode: 1 },
  ];
  let catalogCalls = 0;
  const deps = {
    publicApiUrl: API,
    publicWebUrl: "https://site.example.test",
    sessionFile,
    verifyDevice: (id: string, key: string) => (keys[id.toUpperCase()] && keys[id.toUpperCase()] === key.toUpperCase() ? { deviceId: id.toUpperCase() } : null),
    deviceInfo: (id: string) => devices[id.toUpperCase()] ?? null,
    playlists: () => playlists,
    catalog: async (_url: string) => {
      catalogCalls++;
      if (opts.catalogFails) throw new Error("upstream_503");
      return { channels };
    },
    seriesInfo: async (_url: string, sid: number) => ({
      name: "Série Y", cover: "http://img.test/s.jpg",
      seasons: [{ season: 1, episodes: [{ name: "Ep 1", url: `http://prov.test/series/u/p/${sid}1.mp4`, season: 1, episode: 1 }] }],
    }),
    failedLoginsPer15Min: opts.failLimit ?? 100,
  };
  const make = () => {
    const app = express();
    app.set("trust proxy", 1);
    app.use(express.json());
    app.use("/msx", createMsxRouter(deps));
    const server = app.listen(0);
    const base = () => `http://127.0.0.1:${(server.address() as AddressInfo).port}/msx`;
    const get = async (p: string, headers: Record<string, string> = {}) => {
      // como o MSX: acrescenta v (versão) e t (horário) em todo pedido
      const res = await fetch(base() + p + (p.includes("?") ? "&" : "?") + `v=0.1.168&t=${Date.now()}`, { headers });
      return { status: res.status, json: (await res.json()) as any, headers: res.headers };
    };
    return { get, close: () => server.close() };
  };
  return { make, devices, keys, sessionFile, catalogCalls: () => catalogCalls };
}

async function login(get: (p: string) => Promise<any>, id: string, key: string, tv = TV) {
  const step1 = await get(`/login/device.json?id=${tv}&input=${encodeURIComponent(id)}`);
  const m = String(step1.json.action).match(/^content:request:interaction:(\S+?)&input=\{INPUT\}\|/);
  assert.ok(m, "passo 1 abre o teclado da Key");
  const keyUrl = new URL(m![1]);
  return get(`/login/key.json${keyUrl.search}&input=${encodeURIComponent(key)}`);
}

test("start.json aponta para o menu com {ID} e {PLATFORM}", async () => {
  const s = setup(); const api = s.make();
  try {
    const r = await api.get("/start.json");
    assert.equal(r.status, 200);
    assert.equal(r.json.name, "Hugo Player");
    assert.equal(r.json.parameter, `menu:${API}/msx/menu.json?id={ID}&platform={PLATFORM}`);
  } finally { api.close(); }
});

test("sem {ID} válido pede para atualizar o MSX; sem login mostra Entrar", async () => {
  const s = setup(); const api = s.make();
  try {
    const old = await api.get("/menu.json?id={ID}");
    assert.match(JSON.stringify(old.json), /Atualize o Media Station X/);
    const r = await api.get(`/menu.json?id=${TV}`);
    assert.equal(r.json.menu[0].label, "Entrar");
    assert.match(r.json.menu[0].data.pages[0].items[1].action, /interaction\/input\.html$/);
    const en = await api.get(`/menu.json?id=${TV}`, { "accept-language": "en-US,en;q=0.9" });
    assert.equal(en.json.menu[0].label, "Sign in");
    const es = await api.get(`/menu.json?id=${TV}`, { "accept-language": "es-AR" });
    assert.equal(es.json.menu[0].label, "Entrar");
    assert.equal(es.json.menu[1].label, "Cómo usar");
  } finally { api.close(); }
});

test("login: ID inexistente e Key errada dão a mesma resposta; certo recarrega e mostra as fontes", async () => {
  const s = setup(); const api = s.make();
  try {
    const none = await login(api.get, "CC:00:00:00:00:09", "QUALQUER");
    const wrong = await login(api.get, "AA:00:00:00:00:01", "ERRADA12");
    assert.deepEqual(none.json, wrong.json);
    assert.match(wrong.json.action, /^error:/);
    const ok = await login(api.get, "aa0000000001", "goodkey1");
    assert.deepEqual(ok.json, { action: "reload" });
    const menu = await api.get(`/menu.json?id=${TV}&platform=tizen`);
    const labels = menu.json.menu.map((m: any) => m.label);
    assert.deepEqual(labels.slice(0, 3), ["Minhas fontes", "Fonte A", "Com PIN"]);
    assert.ok(!labels.includes("Outra"), "não mostra fonte de outro aparelho");
    assert.ok(!JSON.stringify(menu.json).includes("password=p"), "menu não expõe o link da fonte");
    // sessão salva em arquivo (só hash do ID da TV)
    const saved = fs.readFileSync(s.sessionFile, "utf8");
    assert.ok(!saved.includes(TV));
    assert.ok(saved.includes("AA:00:00:00:00:01"));
  } finally { api.close(); }
});

test("muitas Keys erradas → 429", async () => {
  const s = setup({ failLimit: 3 }); const api = s.make();
  try {
    for (let i = 0; i < 3; i++) assert.equal((await login(api.get, "AA:00:00:00:00:01", "ERRADA" + i)).status, 200);
    const blocked = await login(api.get, "AA:00:00:00:00:01", "GOODKEY1");
    assert.equal(blocked.status, 429);
    assert.match(blocked.json.action, /^error:/);
  } finally { api.close(); }
});

test("plano vencido: só a página de comprar no site, sem conteúdo", async () => {
  const s = setup(); const api = s.make();
  try {
    assert.equal((await login(api.get, "BB:00:00:00:00:02", "EXPKEY22")).json.action, "reload");
    const menu = await api.get(`/menu.json?id=${TV}`);
    assert.equal(menu.json.menu[0].label, "Plano inativo");
    assert.match(JSON.stringify(menu.json), /site\.example\.test/);
    assert.ok(!JSON.stringify(menu.json).includes("source.json"));
    const src = await api.get(`/source.json?id=${TV}&pl=p3`);
    assert.equal(src.json.headline, "Plano inativo");
    assert.equal(s.catalogCalls(), 0);
  } finally { api.close(); }
});

test("conteúdo: categorias, itens com link direto do provedor, série e paginação", async () => {
  const s = setup(); const api = s.make();
  try {
    await login(api.get, "AA:00:00:00:00:01", "GOODKEY1");
    const src = await api.get(`/source.json?id=${TV}&pl=p1&platform=tizen`);
    assert.deepEqual(src.json.items.map((i: any) => i.label), ["TV ao vivo", "Filmes", "Séries", "Buscar"]);
    const cats = await api.get(`/cats.json?id=${TV}&pl=p1&k=live&platform=tizen`);
    assert.equal(cats.json.items[0].label, "Abertos");
    const paging = cats.json.items[0].action as string;
    assert.match(paging, /paging\.html$/);
    const itemsUrl = new URL(paging.replace(/^content:request:interaction:/, "").split("|")[0].replace("{OFFSET}", "0").replace("{LIMIT}", "48"));
    const items = await api.get(`/items.json${itemsUrl.search}`);
    assert.equal(items.json.items[0].action, "video:http://prov.test/live/u/p/101.ts", "Samsung toca o .ts direto");
    assert.equal(items.json.items[0].title, "Canal 1", "sem chaves de expressão do MSX");
    // LG/webOS: mesma URL do provedor em .m3u8
    const lg = await api.get(`/items.json${itemsUrl.search.replace("platform=tizen", "platform=webos")}`);
    assert.equal(lg.json.items[0].action, "video:http://prov.test/live/u/p/101.m3u8");
    // nenhum vídeo passa pelo servidor
    assert.ok(!JSON.stringify(items.json).includes("video:" + API));
    const page2 = await api.get(`/items.json${itemsUrl.search.replace("offset=0", "offset=1").replace("limit=48", "limit=1")}`);
    assert.equal(page2.json.items.length, 1);
    assert.equal(page2.json.items[0].title, "Canal 2");
    // série Xtream
    const sc = await api.get(`/cats.json?id=${TV}&pl=p1&k=series`);
    const sUrl = new URL(sc.json.items[0].action.replace(/^content:request:interaction:/, "").split("|")[0].replace("{OFFSET}", "0").replace("{LIMIT}", "48"));
    const shows = await api.get(`/items.json${sUrl.search}`);
    assert.match(shows.json.items[0].action, /^content:https:\/\/api\.example\.test\/msx\/series\.json\?/);
    const ser = await api.get(`/series.json?id=${TV}&pl=p1&sid=301`);
    assert.equal(ser.json.items[0].action, "video:http://prov.test/series/u/p/3011.mp4");
    // série M3U (episódios agrupados e em ordem)
    const idx = buildIndex([
      { name: "Show S01E02", url: "http://m3u.test/s1e2.mp4", group: "Séries M3U", type: "series", seriesName: "Show", season: 1, episode: 2 },
      { name: "Show S01E01", url: "http://m3u.test/s1e1.mp4", group: "Séries M3U", type: "series", seriesName: "Show", season: 1, episode: 1 },
    ]);
    assert.equal(idx.series[0].shows!.length, 1);
    const show = await api.get(`/show.json?id=${TV}&pl=p1&h=${idx.series[0].h}&s=0`);
    assert.deepEqual(show.json.items.map((i: any) => i.action), ["video:http://m3u.test/s1e1.mp4", "video:http://m3u.test/s1e2.mp4"]);
    // busca
    const search = await api.get(`/search.json?id=${TV}&pl=p1&input=filme`);
    assert.equal(search.json.items[0].action, "video:http://prov.test/movie/u/p/201.mkv");
    // catálogo fica em memória (1 busca para várias páginas)
    assert.equal(s.catalogCalls(), 1);
  } finally { api.close(); }
});

test("fonte de outro aparelho não abre; fonte com PIN pede PIN", async () => {
  const s = setup(); const api = s.make();
  try {
    await login(api.get, "AA:00:00:00:00:01", "GOODKEY1");
    const other = await api.get(`/source.json?id=${TV}&pl=p3`);
    assert.ok(!other.json.items);
    assert.match(JSON.stringify(other.json), /Não encontrado/);
    const locked = await api.get(`/source.json?id=${TV}&pl=p2`);
    assert.equal(locked.json.headline, "Fonte protegida");
    const bad = await api.get(`/pin.json?id=${TV}&pl=p2&input=9999`);
    assert.match(bad.json.action, /^error:/);
    const good = await api.get(`/pin.json?id=${TV}&pl=p2&input=1234`);
    assert.match(good.json.action, /^content:https:\/\/api\.example\.test\/msx\/source\.json/);
    const open = await api.get(`/source.json?id=${TV}&pl=p2`);
    assert.ok(Array.isArray(open.json.items));
  } finally { api.close(); }
});

test("Key trocada no painel derruba a sessão; Sair apaga; sessão sobrevive a reinício", async () => {
  const s = setup(); let api = s.make();
  try {
    await login(api.get, "AA:00:00:00:00:01", "GOODKEY1");
    api.close();
    api = s.make(); // "reinício": novo router lendo o arquivo
    const after = await api.get(`/menu.json?id=${TV}`);
    assert.equal(after.json.menu[1].label, "Fonte A");
    s.devices["AA:00:00:00:00:01"].keyHash = "novo";
    const reset = await api.get(`/menu.json?id=${TV}`);
    assert.equal(reset.json.menu[0].label, "Entrar");
    s.devices["AA:00:00:00:00:01"].keyHash = "h1";
    await login(api.get, "AA:00:00:00:00:01", "GOODKEY1");
    const out = await api.get(`/logout.json?id=${TV}`);
    assert.equal(out.json.response.data.action, "reload");
    assert.equal((await api.get(`/menu.json?id=${TV}`)).json.menu[0].label, "Entrar");
  } finally { api.close(); }
});

test("provedor fora do ar: página de erro, sem quebrar", async () => {
  const s = setup({ catalogFails: true }); const api = s.make();
  try {
    await login(api.get, "AA:00:00:00:00:01", "GOODKEY1");
    const r = await api.get(`/source.json?id=${TV}&pl=p1`);
    assert.equal(r.status, 200);
    assert.match(r.json.headline, /Não foi possível/);
  } finally { api.close(); }
});

test("uma licença = uma TV: entrar em outra TV desconecta a primeira", async () => {
  const s = setup(); const api = s.make();
  try {
    await login(api.get, "AA:00:00:00:00:01", "GOODKEY1", "tvSalaAAAAAA");
    assert.equal((await api.get("/menu.json?id=tvSalaAAAAAA")).json.menu[1].label, "Fonte A");
    await login(api.get, "AA:00:00:00:00:01", "GOODKEY1", "tvQuartoBBBB");
    assert.equal((await api.get("/menu.json?id=tvQuartoBBBB")).json.menu[1].label, "Fonte A");
    assert.equal((await api.get("/menu.json?id=tvSalaAAAAAA")).json.menu[0].label, "Entrar");
  } finally { api.close(); }
});

test("helpers", () => {
  assert.equal(playUrl("http://h.test/live/a/b/1.ts", "live", "webos"), "http://h.test/live/a/b/1.m3u8");
  assert.equal(playUrl("http://h.test/live/a/b/1.ts", "live", "tizen"), "http://h.test/live/a/b/1.ts");
  assert.equal(playUrl("http://h.test/movie/a/b/1.ts", "movie", "webos"), "http://h.test/movie/a/b/1.ts");
  assert.equal(msxText("{ico:x} Nome"), "ico:x Nome");
});
