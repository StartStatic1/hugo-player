import { Router, type Request, type Response, type NextFunction } from "express";
import rateLimit from "express-rate-limit";
import { searchTmdb, getTmdbDetails, getTmdbSimilar } from "./tmdb.js";

/**
 * Proxy TMDB (a chave fica no servidor).
 * - Com x-device-id/x-device-key: o aparelho precisa existir e ter licença ativa (igual ao /subtitles).
 * - Sem cabeçalhos: modo "compat" (padrão) ainda atende apps antigos, com limite por IP mais baixo;
 *   modo "strict" (TMDB_AUTH=strict) recusa. Trocar para strict quando a versão mínima obrigatória
 *   já incluir o app que manda os cabeçalhos.
 */
export interface TmdbRouterDeps {
  authenticate: (deviceId: string | undefined, deviceKey: string | undefined) => boolean;
  mode?: () => "strict" | "compat";
  search?: typeof searchTmdb;
  details?: typeof getTmdbDetails;
  similar?: typeof getTmdbSimilar;
  /** pedidos sem cabeçalho por IP por minuto no modo compat */
  anonPerMinute?: number;
}

export function tmdbAuthMode(env = process.env.TMDB_AUTH): "strict" | "compat" {
  return String(env ?? "").trim().toLowerCase() === "strict" ? "strict" : "compat";
}

const ID_RE = /^\d{1,10}$/;

export function createTmdbRouter(deps: TmdbRouterDeps): Router {
  const r = Router();
  const mode = deps.mode ?? (() => tmdbAuthMode());
  const search = deps.search ?? searchTmdb;
  const details = deps.details ?? getTmdbDetails;
  const similar = deps.similar ?? getTmdbSimilar;
  const anonLimit = rateLimit({ windowMs: 60_000, limit: deps.anonPerMinute ?? 60, standardHeaders: true, legacyHeaders: false });

  r.use((req: Request, res: Response, next: NextFunction) => {
    const id = req.header("x-device-id");
    const key = req.header("x-device-key");
    if (id || key) {
      if (!deps.authenticate(id, key)) return res.status(401).json({ error: "invalid_credentials" });
      return next();
    }
    if (mode() === "strict") return res.status(401).json({ error: "invalid_credentials" });
    return anonLimit(req, res, next);
  });

  const fail = (res: Response) => res.status(502).json({ error: "tmdb_unavailable" });

  r.get("/search", async (req, res) => {
    const type = (req.query.type as string) === "tv" ? "tv" : "movie";
    const query = typeof req.query.q === "string" ? req.query.q.trim().slice(0, 200) : "";
    if (!query) return res.status(400).json({ error: "missing_query" });
    try {
      res.json(await search(type, query));
    } catch {
      fail(res);
    }
  });

  r.get("/details/:type/:id", async (req, res) => {
    const type = req.params.type === "tv" ? "tv" : "movie";
    if (!ID_RE.test(req.params.id)) return res.status(400).json({ error: "invalid_id" });
    try {
      res.json(await details(type, req.params.id));
    } catch {
      fail(res);
    }
  });

  r.get("/similar/:type/:id", async (req, res) => {
    const type = req.params.type === "tv" ? "tv" : "movie";
    if (!ID_RE.test(req.params.id)) return res.status(400).json({ error: "invalid_id" });
    try {
      res.json(await similar(type, req.params.id));
    } catch {
      fail(res);
    }
  });
  return r;
}
