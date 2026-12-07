import { test } from "node:test";
import assert from "node:assert/strict";
import { parseM3UChannels } from "../content/m3u-channels.js";

const M3U = `\uFEFF#EXTM3U url-tvg="http://epg/x.xml"
#EXTINF:-1 tvg-id="globo.br" tvg-logo="http://l/g.png" group-title="Abertos, HD",Globo HD
#EXTVLCOPT:http-user-agent=MeuPlayer/1.0
#EXTVLCOPT:http-referrer=http://site.example/
http://h:80/live/u/p/1.ts
#EXTINF:-1,Sem Grupo
http://h:80/live/u/p/2.ts
#EXTINF:-1 group-title="Filmes",Filme Teste (2020)
http://h:80/movie/u/p/3.mp4
#EXTINF:-1 group-title="Series",Show S01E02
http://h:80/series/u/p/4.mkv
#EXTINF:-1 tvg-name="X",
#EXTGRP:Esportes
http://h:80/live/u/p/5.ts`;

test("/channels usa o parser completo: UA/Referer, vírgula entre aspas, grupo padrão Geral, BOM", () => {
  const r = parseM3UChannels(M3U);
  assert.equal(r.channels.length, 5);
  const [a, b, c, d, e] = r.channels;
  assert.equal(a.name, "Globo HD");
  assert.equal(a.group, "Abertos, HD");
  assert.equal(a.userAgent, "MeuPlayer/1.0");
  assert.equal(a.referrer, "http://site.example/");
  assert.equal(a.epgId, "globo.br");
  assert.equal(a.logo, "http://l/g.png");
  assert.equal(a.type, "live");
  assert.equal(b.group, "Geral");
  assert.equal(b.userAgent, undefined, "UA não vaza para a entrada seguinte");
  assert.equal(c.type, "movie");
  assert.equal(d.type, "series");
  assert.equal(d.season, 1);
  assert.equal(d.episode, 2);
  assert.equal(e.group, "Esportes");
  assert.equal(e.name, "X");
  assert.deepEqual(r.stats, { total: 5, live: 3, movie: 1, series: 1 });
  assert.deepEqual(r.categories.map((x) => x.name), ["Abertos, HD", "Geral", "Filmes", "Series", "Esportes"]);
  assert.ok(Object.keys(r).includes("timestamp"));
});
