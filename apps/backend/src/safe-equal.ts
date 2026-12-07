import { createHash, timingSafeEqual } from "node:crypto";

/** Compara segredos (ex.: ADMIN_TOKEN) em tempo constante; hash antes para não vazar nem o tamanho. */
export function safeEqualSecret(given: string | undefined | null, expected: string | undefined | null): boolean {
  if (!given || !expected) return false;
  const a = createHash("sha256").update(given).digest();
  const b = createHash("sha256").update(expected).digest();
  return timingSafeEqual(a, b);
}
