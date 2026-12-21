import { randomUUID } from "node:crypto";
import { mkdir, readFile, rename, writeFile } from "node:fs/promises";
import path from "node:path";
import { z } from "zod";

export interface CrashReport {
  id: string;
  receivedAt: string;
  deviceId: string;
  appVersion: string;
  versionCode?: number;
  androidVersion: string;
  deviceModel: string;
  deviceManufacturer?: string;
  lastStep: string;
  reason: string;
  exitDetail?: string;
  summary: string;
  occurredAt?: string;
  thread?: string;
}

export const crashInputSchema = z.object({
  appVersion: z.string().trim().min(1).max(60),
  versionCode: z.number().int().min(0).max(1_000_000).optional(),
  androidVersion: z.string().trim().min(1).max(60),
  deviceModel: z.string().trim().min(1).max(120),
  deviceManufacturer: z.string().trim().max(100).optional(),
  lastStep: z.string().trim().max(200).optional().default("-"),
  reason: z.string().trim().min(1).max(400),
  exitDetail: z.string().trim().max(400).optional(),
  summary: z.string().trim().max(3500).optional().default(""),
  occurredAt: z.string().trim().max(60).optional(),
  thread: z.string().trim().max(100).optional(),
});

export type CrashInput = z.infer<typeof crashInputSchema>;

/** Remove qualquer URL ou credencial que possa aparecer por acaso num stack trace/mensagem. */
export function sanitizeCrashText(value: string | undefined, maxLen: number): string {
  if (!value) return "";
  const cleaned = value
    .replace(/(?:https?|rtmps?|rtsp):\/\/[^\s"'<>]+/gi, "[url-removida]")
    .replace(/\b(username|user|password|pass|token|key|secret)=[^&\s"'<>]+/gi, "$1=[removido]")
    .replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F]/g, " ")
    .trim();
  return cleaned.length > maxLen ? cleaned.slice(0, maxLen) + "…" : cleaned;
}

export function displayDeviceModel(manufacturer: string | undefined, model: string): string {
  const m = model.trim();
  const mf = (manufacturer ?? "").trim();
  if (!mf) return m || "Desconhecido";
  if (m.toLowerCase().startsWith(mf.toLowerCase())) return m;
  return `${mf} ${m}`.trim();
}

export interface CrashStoreOptions {
  filePath?: string;
  maxEntries?: number;
  maxPerHour?: number;
  now?: () => number;
}

export interface CrashListResult {
  total: number;
  filtered: number;
  byModel: { model: string; count: number }[];
  byVersion: { version: string; count: number }[];
  crashes: CrashReport[];
}

export class CrashStore {
  private readonly filePath: string;
  private readonly maxEntries: number;
  private readonly maxPerHour: number;
  private readonly now: () => number;
  private loaded = false;
  private loading: Promise<void> | null = null;
  private items: CrashReport[] = [];
  private deviceHits = new Map<string, number[]>();
  private saveTimer: NodeJS.Timeout | null = null;
  private writing: Promise<void> = Promise.resolve();

  constructor(opts: CrashStoreOptions = {}) {
    const dataFile = path.resolve(process.env.DATA_FILE ?? "./data/db.json");
    this.filePath = opts.filePath ?? path.join(path.dirname(dataFile), "crashes.json");
    this.maxEntries = opts.maxEntries ?? 300;
    this.maxPerHour = opts.maxPerHour ?? 10;
    this.now = opts.now ?? (() => Date.now());
  }

  async ensureLoaded(): Promise<void> {
    if (this.loaded) return;
    if (!this.loading) {
      this.loading = (async () => {
        try {
          const raw = await readFile(this.filePath, "utf8");
          const parsed = JSON.parse(raw);
          if (Array.isArray(parsed)) {
            this.items = parsed.slice(0, this.maxEntries);
          } else if (parsed && Array.isArray(parsed.crashes)) {
            this.items = parsed.crashes.slice(0, this.maxEntries);
          } else {
            this.items = [];
          }
        } catch {
          this.items = [];
        }
        this.loaded = true;
      })();
    }
    await this.loading;
  }

  private scheduleSave() {
    if (this.saveTimer) return;
    this.saveTimer = setTimeout(() => {
      this.saveTimer = null;
      void this.flush();
    }, 1500);
    this.saveTimer.unref?.();
  }

  async flush(): Promise<void> {
    if (this.saveTimer) {
      clearTimeout(this.saveTimer);
      this.saveTimer = null;
    }
    const snapshot = JSON.stringify({ crashes: this.items }, null, 2);
    this.writing = this.writing.then(async () => {
      await mkdir(path.dirname(this.filePath), { recursive: true });
      const tmp = `${this.filePath}.tmp`;
      await writeFile(tmp, snapshot, "utf8");
      await rename(tmp, this.filePath);
    }).catch((err) => {
      console.warn("[crashes] falha ao salvar crashes.json:", (err as Error).message);
    });
    await this.writing;
  }

  async add(deviceId: string, input: CrashInput): Promise<{ ok: true; report: CrashReport } | { ok: false; error: "rate_limited" }> {
    await this.ensureLoaded();
    const t = this.now();
    const key = deviceId.trim().toUpperCase();
    const windowMs = 60 * 60 * 1000;
    const recent = (this.deviceHits.get(key) ?? []).filter((ts) => t - ts < windowMs);
    if (recent.length >= this.maxPerHour) {
      this.deviceHits.set(key, recent);
      return { ok: false, error: "rate_limited" };
    }
    recent.push(t);
    this.deviceHits.set(key, recent);

    const manufacturer = sanitizeCrashText(input.deviceManufacturer, 80) || undefined;
    const model = sanitizeCrashText(input.deviceModel, 100) || "Desconhecido";
    const exitDetail = sanitizeCrashText(input.exitDetail, 300) || undefined;
    const occurredAt = sanitizeCrashText(input.occurredAt, 40) || undefined;
    const thread = sanitizeCrashText(input.thread, 80) || undefined;

    const report: CrashReport = {
      id: randomUUID(),
      receivedAt: new Date(t).toISOString(),
      deviceId: key,
      appVersion: sanitizeCrashText(input.appVersion, 40) || "?",
      ...(typeof input.versionCode === "number" ? { versionCode: input.versionCode } : {}),
      androidVersion: sanitizeCrashText(input.androidVersion, 40) || "?",
      deviceModel: model,
      ...(manufacturer ? { deviceManufacturer: manufacturer } : {}),
      lastStep: sanitizeCrashText(input.lastStep, 160) || "-",
      reason: sanitizeCrashText(input.reason, 300) || "Erro desconhecido",
      ...(exitDetail ? { exitDetail } : {}),
      summary: sanitizeCrashText(input.summary, 2500),
      ...(occurredAt ? { occurredAt } : {}),
      ...(thread ? { thread } : {}),
    };

    this.items.unshift(report);
    if (this.items.length > this.maxEntries) {
      this.items.length = this.maxEntries;
    }
    this.scheduleSave();
    return { ok: true, report };
  }

  async list(filters: { model?: string; version?: string; limit?: number } = {}): Promise<CrashListResult> {
    await this.ensureLoaded();
    const modelQ = (filters.model ?? "").trim().toLowerCase();
    const verQ = (filters.version ?? "").trim().toLowerCase();
    const limit = Math.min(Math.max(filters.limit ?? 300, 1), 300);

    const modelCounts = new Map<string, number>();
    const verCounts = new Map<string, number>();
    for (const c of this.items) {
      const m = displayDeviceModel(c.deviceManufacturer, c.deviceModel);
      modelCounts.set(m, (modelCounts.get(m) ?? 0) + 1);
      verCounts.set(c.appVersion, (verCounts.get(c.appVersion) ?? 0) + 1);
    }

    const matched = this.items.filter((c) => {
      if (modelQ) {
        const full = displayDeviceModel(c.deviceManufacturer, c.deviceModel).toLowerCase();
        if (!full.includes(modelQ) && !c.deviceModel.toLowerCase().includes(modelQ)) return false;
      }
      if (verQ && !c.appVersion.toLowerCase().includes(verQ)) return false;
      return true;
    });

    const byModel = [...modelCounts.entries()]
      .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))
      .map(([model, count]) => ({ model, count }));
    const byVersion = [...verCounts.entries()]
      .sort((a, b) => b[1] - a[1] || b[0].localeCompare(a[0]))
      .map(([version, count]) => ({ version, count }));

    return {
      total: this.items.length,
      filtered: matched.length,
      byModel,
      byVersion,
      crashes: matched.slice(0, limit),
    };
  }

  async clear(): Promise<number> {
    await this.ensureLoaded();
    const count = this.items.length;
    this.items = [];
    this.deviceHits.clear();
    await this.flush();
    return count;
  }
}

export const defaultCrashStore = new CrashStore();
