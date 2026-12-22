/** Fetch de metadados Xtream com timeout curto e, se configurado, proxy de egress. Só player_api.php / get.php — nunca vídeo. */
import { execFile } from "node:child_process";
import { promisify } from "node:util";

const execFileAsync = promisify(execFile);

export const PLAYER_API_TIMEOUT_MS = 15_000;
export const GET_PHP_TIMEOUT_MS = 45_000;

const IPTV_UA = "VLC/3.0.20 LibVLC/3.0.20";

/** Só player_api.php e get.php (catálogo). Recusa live/movie/series e qualquer outro caminho. */
export function isMetadataUrl(raw: string): boolean {
  try {
    const u = new URL(raw);
    if (!/^https?:$/.test(u.protocol)) return false;
    return /\/(player_api|get)\.php$/i.test(u.pathname);
  } catch {
    return false;
  }
}

export function networkErrorCode(e: any): string {
  return String(e?.cause?.code ?? e?.code ?? e?.cause?.name ?? e?.name ?? "").slice(0, 40);
}

/** DNS, TLS, conexão recusada/reset, timeout de connect ou abort do nosso timer. */
export function isNetworkFailure(e: any): boolean {
  if (!e) return false;
  if (e.name === "AbortError" || e.name === "TimeoutError") return true;
  if (e.name === "TypeError" && /fetch failed/i.test(String(e.message))) return true;
  const code = networkErrorCode(e);
  return !!code && /^(E[A-Z]+|UND_ERR_.*|CERT_.*|ERR_TLS.*|ERR_SSL.*|DEPTH_ZERO.*|UNABLE_TO_.*|SELF_SIGNED.*|TimeoutError|AbortError)$/.test(code);
}

export type FetchLike = (input: string, init?: RequestInit) => Promise<Response>;

function abortError(): Error {
  const e = new Error("timeout");
  e.name = "AbortError";
  return e;
}

export async function fetchDirect(
  url: string,
  opts: { timeoutMs: number; headers?: Record<string, string>; fetcher?: FetchLike; userAgent?: string },
): Promise<Response> {
  const fetcher = opts.fetcher ?? fetch;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), opts.timeoutMs);
  try {
    const req = fetcher(url, {
      signal: controller.signal,
      redirect: "follow",
      headers: {
        "User-Agent": opts.userAgent ?? IPTV_UA,
        Accept: "*/*",
        ...(opts.headers ?? {}),
      },
    });
    // Promise.race: o timer vale mesmo se o fetcher ignorar o AbortSignal
    const timeout = new Promise<Response>((_, reject) => {
      if (controller.signal.aborted) return reject(abortError());
      controller.signal.addEventListener("abort", () => reject(abortError()), { once: true });
    });
    return await Promise.race([req, timeout]);
  } finally {
    clearTimeout(timer);
  }
}

function egressProxyUrl(): string {
  return String(process.env.XTREAM_EGRESS_PROXY ?? "").trim();
}

export function egressProxyConfigured(): boolean {
  return !!egressProxyUrl();
}

/** Tira URL/credencial de proxy de mensagens — nunca logar o valor de XTREAM_EGRESS_PROXY. */
export function sanitizeProxyError(msg: string): string {
  let s = String(msg || "");
  const proxy = egressProxyUrl();
  if (proxy) s = s.split(proxy).join("[proxy]");
  s = s.replace(/[a-z][a-z0-9+.-]*:\/\/[^\s'"]+/gi, "[url]");
  return s.slice(0, 200);
}

export type CurlRunner = (args: string[], timeoutMs: number) => Promise<{ stdout: string; stderr?: string }>;

export const EGRESS_CURL_MAX_BUFFER = 128 * 1024 * 1024;

async function defaultCurl(args: string[], timeoutMs: number) {
  return execFileAsync("curl", args, { timeout: timeoutMs + 2000, maxBuffer: EGRESS_CURL_MAX_BUFFER });
}

/** Detecta resposta HTML (ex.: "Welcome to nginx!", página de erro/bloqueio) no lugar de JSON/M3U. */
export function looksLikeHtml(text: string): boolean {
  const t = String(text ?? "").replace(/^\uFEFF/, "").trimStart().slice(0, 512);
  return /^(?:<!doctype\s+html\b|<html[\s>]|<head[\s>]|<body[\s>]|<title[\s>])/i.test(t);
}

function isRetryableProxyTlsOrConnError(e: any): boolean {
  const msg = String(e?.message || "") + " " + String(e?.stderr || "");
  return /curl:\s*\((?:35|52|56)\)|wrong version number|sslv3 alert|SSL routines|Empty reply from server|Recv failure/i.test(msg);
}

/** 403 = bloqueio de IP; 503/520-530 costumam ser WAF/Cloudflare barrando datacenter. */
export function shouldRetryViaProxy(status: number): boolean {
  return status === 403 || status === 503 || (status >= 520 && status <= 530);
}

/**
 * Baixa só player_api.php ou get.php pelo proxy de egress (metadados).
 * Recusa qualquer outra URL (live/movie/series). Não inclui a URL do proxy em erros.
 */
export async function fetchViaEgressProxy(
  url: string,
  opts: { timeoutMs: number; proxyUrl?: string; curl?: CurlRunner; userAgent?: string },
): Promise<Response> {
  if (!isMetadataUrl(url)) throw new Error("egress_proxy_metadata_only");
  const proxy = (opts.proxyUrl ?? egressProxyUrl()).trim();
  if (!proxy) throw new Error("egress_proxy_not_configured");

  const timeoutSec = Math.max(5, Math.ceil(opts.timeoutMs / 1000));
  const ua = opts.userAgent ?? IPTV_UA;
  const args = [
    "-sS",
    "-L",
    "-k",
    "--http1.1",
    "--max-time",
    String(timeoutSec),
    "-A",
    ua,
    "-H",
    "Accept: */*",
    "-w",
    "\n__HUGO_HTTP__:%{http_code}",
  ];
  if (/^socks5h?:\/\//i.test(proxy)) args.push("--socks5-hostname", proxy.replace(/^socks5h?:\/\//i, ""));
  else args.push("-x", proxy);
  args.push(url);

  const curl = opts.curl ?? defaultCurl;
  let lastErr: any;
  for (let attempt = 0; attempt < 2; attempt++) {
    try {
      const { stdout } = await curl(args, opts.timeoutMs);
      const marker = "\n__HUGO_HTTP__:";
      const idx = stdout.lastIndexOf(marker);
      let body = stdout;
      let status = 0;
      if (idx >= 0) {
        body = stdout.slice(0, idx);
        status = Number(stdout.slice(idx + marker.length).trim()) || 0;
      }
      return new Response(body, { status: status || 502 });
    } catch (e: any) {
      lastErr = e;
      // Proxy residencial rotativo: nó ruim com erro SSL (35) ou reset (52/56) tenta 1x em outro nó
      if (attempt === 0 && isRetryableProxyTlsOrConnError(e)) continue;
      break;
    }
  }
  const err = new Error("egress_proxy_failed: " + sanitizeProxyError(lastErr?.message || "error"));
  (err as any).cause = { code: networkErrorCode(lastErr) || "EGRESS_PROXY" };
  throw err;
}

export async function fetchMetadata(
  url: string,
  opts: {
    timeoutMs: number;
    headers?: Record<string, string>;
    fetcher?: FetchLike;
    curl?: CurlRunner;
    proxyUrl?: string;
    skipDirect?: boolean;
    userAgent?: string;
  },
): Promise<Response> {
  let last: any;
  if (!opts.skipDirect) {
    try {
      const res = await fetchDirect(url, opts);
      if (shouldRetryViaProxy(res.status)) last = { status: res.status, response: res };
      else return res;
    } catch (e) {
      last = e;
      if (!isNetworkFailure(e)) throw e;
    }
  }
  const proxy = (opts.proxyUrl ?? egressProxyUrl()).trim();
  if (proxy && isMetadataUrl(url)) {
    try {
      return await fetchViaEgressProxy(url, { ...opts, proxyUrl: proxy });
    } catch (e) {
      last = e;
    }
  }
  if (last?.response) return last.response;
  throw last || new Error("fetch_failed");
}
