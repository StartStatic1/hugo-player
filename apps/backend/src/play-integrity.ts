import crypto from "node:crypto";
import fs from "node:fs";

/**
 * Play Integrity no servidor (item #3) — DESLIGADO por padrão.
 *
 * PLAY_INTEGRITY=off     (padrão) nada muda: as vantagens da Play continuam pelo packageName/versão.
 * PLAY_INTEGRITY=log     confere o token quando vier e só anota o resultado no log (sem efeito).
 * PLAY_INTEGRITY=enforce vantagens da Play (dias de teste, isenção do limite por IP, ledger da Play)
 *                        só com veredito bom do Google. Sem token / veredito ruim → regras do sideload.
 *                        Falha de infraestrutura (sem credencial, Google fora) → não pune o usuário (fail-open).
 * Nunca bloqueia o cadastro: só decide as vantagens da Play.
 *
 * Config: PLAY_INTEGRITY_PACKAGE (padrão com.hugoplayer.app) e PLAY_INTEGRITY_SA_FILE (JSON da conta de serviço
 * do Google Cloud com acesso à Play Integrity API).
 * App (branch da Play): manda `integrityToken` no POST /devices/register, pedido com
 * requestHash = requestHashFor(deviceId) (sha256 hex de "hugo-register:" + DEVICE_ID em maiúsculas).
 */
export type IntegrityMode = "off" | "log" | "enforce";

export function playIntegrityMode(env: NodeJS.ProcessEnv = process.env): IntegrityMode {
  const v = String(env.PLAY_INTEGRITY ?? "").trim().toLowerCase();
  return v === "log" || v === "enforce" ? v : "off";
}

export function requestHashFor(deviceId: string): string {
  return crypto.createHash("sha256").update("hugo-register:" + deviceId.trim().toUpperCase()).digest("hex");
}

export interface Verdict { ok: boolean; reasons: string[] }

/** Julga o payload decodificado (tokenPayloadExternal) do Google. Puro, testável. */
export function judgeVerdict(p: any, expect: { packageName: string; requestHash: string; nowMs?: number; maxAgeMs?: number }): Verdict {
  const reasons: string[] = [];
  const now = expect.nowMs ?? Date.now();
  const rd = p?.requestDetails ?? {};
  if (rd.requestPackageName !== expect.packageName) reasons.push("package");
  if (rd.requestHash !== expect.requestHash) reasons.push("request_hash");
  const ts = Number(rd.timestampMillis);
  if (!Number.isFinite(ts) || Math.abs(now - ts) > (expect.maxAgeMs ?? 10 * 60_000)) reasons.push("stale");
  if (p?.appIntegrity?.appRecognitionVerdict !== "PLAY_RECOGNIZED") reasons.push("app_not_recognized");
  if (p?.appIntegrity?.packageName && p.appIntegrity.packageName !== expect.packageName) reasons.push("app_package");
  const dev: string[] = p?.deviceIntegrity?.deviceRecognitionVerdict ?? [];
  if (!dev.includes("MEETS_DEVICE_INTEGRITY")) reasons.push("device");
  return { ok: reasons.length === 0, reasons };
}

interface Deps {
  fetch?: typeof fetch;
  saFile?: string;
  timeoutMs?: number;
}

let cachedToken: { token: string; exp: number } | null = null;

async function accessToken(deps: Deps): Promise<string> {
  if (cachedToken && cachedToken.exp - 60_000 > Date.now()) return cachedToken.token;
  const file = deps.saFile ?? process.env.PLAY_INTEGRITY_SA_FILE;
  if (!file) throw new Error("no_service_account");
  const sa = JSON.parse(fs.readFileSync(file, "utf8"));
  const now = Math.floor(Date.now() / 1000);
  const b64 = (o: object) => Buffer.from(JSON.stringify(o)).toString("base64url");
  const unsigned = `${b64({ alg: "RS256", typ: "JWT" })}.${b64({ iss: sa.client_email, scope: "https://www.googleapis.com/auth/playintegrity", aud: sa.token_uri || "https://oauth2.googleapis.com/token", iat: now, exp: now + 3600 })}`;
  const jwt = `${unsigned}.${crypto.sign("RSA-SHA256", Buffer.from(unsigned), sa.private_key).toString("base64url")}`;
  const f = deps.fetch ?? fetch;
  const r = await f(sa.token_uri || "https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion: jwt }).toString(),
    signal: AbortSignal.timeout(deps.timeoutMs ?? 5000),
  });
  if (!r.ok) throw new Error("oauth_" + r.status);
  const j: any = await r.json();
  cachedToken = { token: j.access_token, exp: Date.now() + (Number(j.expires_in) || 3600) * 1000 };
  return cachedToken.token;
}

/** Decodifica o token no Google e julga. Erro de infraestrutura → { infraError }. */
export async function checkIntegrity(token: string, deviceId: string, deps: Deps = {}): Promise<Verdict & { infraError?: string }> {
  const packageName = process.env.PLAY_INTEGRITY_PACKAGE || "com.hugoplayer.app";
  let payload: any;
  try {
    const at = await accessToken(deps);
    const f = deps.fetch ?? fetch;
    const r = await f(`https://playintegrity.googleapis.com/v1/${encodeURIComponent(packageName)}:decodeIntegrityToken`, {
      method: "POST",
      headers: { authorization: `Bearer ${at}`, "content-type": "application/json" },
      body: JSON.stringify({ integrity_token: token }),
      signal: AbortSignal.timeout(deps.timeoutMs ?? 5000),
    });
    if (r.status === 400) return { ok: false, reasons: ["invalid_token"] };
    if (!r.ok) throw new Error("decode_" + r.status);
    payload = ((await r.json()) as any).tokenPayloadExternal;
  } catch (e) {
    return { ok: false, reasons: [], infraError: (e as Error).message.slice(0, 60) };
  }
  return judgeVerdict(payload, { packageName, requestHash: requestHashFor(deviceId) });
}

/**
 * O cadastro pode receber as vantagens da Play? `claimsPlay` = o que o app diz (packageName/versão).
 * off/log → igual a hoje (claimsPlay). enforce → claimsPlay && (veredito ok || erro de infraestrutura).
 */
export async function playPerksAllowed(
  claimsPlay: boolean,
  token: string | undefined,
  deviceId: string,
  mode: IntegrityMode = playIntegrityMode(),
  check: (t: string, id: string) => Promise<Verdict & { infraError?: string }> = checkIntegrity,
): Promise<boolean> {
  if (!claimsPlay || mode === "off") return claimsPlay;
  if (!token) {
    if (mode === "log") console.log("[integrity] play build sem token");
    return mode === "log";
  }
  const v = await check(token, deviceId);
  console.log(`[integrity] mode=${mode} ok=${v.ok} reasons=${v.reasons.join(",") || "-"}${v.infraError ? " infra=" + v.infraError : ""}`);
  if (mode === "log") return true;
  return v.ok || Boolean(v.infraError);
}
