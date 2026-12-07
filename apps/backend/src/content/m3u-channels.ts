import { parseM3U as parseM3UFull } from "./m3u.js";
import { classifyEntry, parseEpisode } from "./classify.js";

export interface M3UChannel {
  name: string;
  url: string;
  logo?: string;
  group?: string;
  type: string;
  seriesName?: string;
  season?: number;
  episode?: number;
  epgId?: string;
  /** #EXTVLCOPT:http-user-agent / http-referrer da própria lista (só quando a lista manda) */
  userAgent?: string;
  referrer?: string;
}

/**
 * JSON do GET /channels e POST /channels/from-m3u a partir de uma M3U. Usa o parser completo
 * (content/m3u.ts: vírgula dentro de aspas, #EXTGRP, #EXTVLCOPT UA/Referer, BOM) mantendo o
 * mesmo formato de antes: grupo padrão "Geral", mesma classificação (nome/grupo/url).
 */
export function parseM3UChannels(content: string) {
  const { entries } = parseM3UFull(content);
  const channels: M3UChannel[] = [];
  const catMap = new Map<string, number>();
  for (const e of entries) {
    // o parser completo usa "Outros" quando não há grupo; aqui o padrão sempre foi "Geral"
    const group = (e.attrs["group-title"] || "").trim() || (e.group && e.group !== "Outros" ? e.group : "") || "Geral";
    const name = e.name.trim();
    const result = classifyEntry({ name, group, url: e.url });
    const type = result.type;
    const ep = result.episode || (type === "series" ? parseEpisode(name) : null);
    channels.push({
      name,
      url: e.url,
      logo: e.logo || "",
      group,
      type,
      seriesName: ep?.show,
      season: ep?.season,
      episode: ep?.episode,
      ...(type === "live" && e.tvgId?.trim() ? { epgId: e.tvgId.trim() } : {}),
      ...(e.userAgent ? { userAgent: e.userAgent } : {}),
      ...(e.referrer ? { referrer: e.referrer } : {}),
    });
    catMap.set(group, (catMap.get(group) || 0) + 1);
  }
  const categories = Array.from(catMap.entries()).map(([name, count], idx) => ({ name, count, position: idx }));
  const stats = {
    total: channels.length,
    live: channels.filter((c) => c.type === "live").length,
    movie: channels.filter((c) => c.type === "movie").length,
    series: channels.filter((c) => c.type === "series").length,
  };
  return { channels, categories, stats, timestamp: Date.now() };
}
