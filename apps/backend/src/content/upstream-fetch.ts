/** Fetch de metadados Xtream com timeout curto. player_api.php / get.php apenas (nunca vídeo). */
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
