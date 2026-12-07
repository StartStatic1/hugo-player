import { test } from "node:test";
import assert from "node:assert/strict";
import { judgeVerdict, playIntegrityMode, playPerksAllowed, requestHashFor } from "../play-integrity.js";

const now = 1_800_000_000_000;
const good = (id = "AA:00:11:22:33:44") => ({
  requestDetails: { requestPackageName: "com.hugoplayer.app", requestHash: requestHashFor(id), timestampMillis: String(now - 1000) },
  appIntegrity: { appRecognitionVerdict: "PLAY_RECOGNIZED", packageName: "com.hugoplayer.app" },
  deviceIntegrity: { deviceRecognitionVerdict: ["MEETS_DEVICE_INTEGRITY"] },
});
const exp = { packageName: "com.hugoplayer.app", requestHash: requestHashFor("aa:00:11:22:33:44"), nowMs: now };

test("modo padrão é off", () => {
  assert.equal(playIntegrityMode({}), "off");
  assert.equal(playIntegrityMode({ PLAY_INTEGRITY: "ENFORCE" }), "enforce");
  assert.equal(playIntegrityMode({ PLAY_INTEGRITY: "x" }), "off");
});

test("veredito bom / ruim", () => {
  assert.deepEqual(judgeVerdict(good(), exp), { ok: true, reasons: [] });
  const bad: any = good();
  bad.appIntegrity.appRecognitionVerdict = "UNRECOGNIZED_VERSION";
  bad.deviceIntegrity.deviceRecognitionVerdict = [];
  bad.requestDetails.requestHash = requestHashFor("outro");
  bad.requestDetails.timestampMillis = String(now - 3600_000);
  assert.deepEqual(judgeVerdict(bad, exp).reasons.sort(), ["app_not_recognized", "device", "request_hash", "stale"]);
});

test("playPerksAllowed: off não muda nada; enforce exige veredito; infra fora não pune", async () => {
  const ok = async () => ({ ok: true, reasons: [] });
  const no = async () => ({ ok: false, reasons: ["device"] });
  const infra = async () => ({ ok: false, reasons: [], infraError: "decode_503" });
  assert.equal(await playPerksAllowed(true, undefined, "id", "off", no), true);
  assert.equal(await playPerksAllowed(false, "t", "id", "enforce", ok), false);
  assert.equal(await playPerksAllowed(true, undefined, "id", "enforce", ok), false);
  assert.equal(await playPerksAllowed(true, "t", "id", "enforce", ok), true);
  assert.equal(await playPerksAllowed(true, "t", "id", "enforce", no), false);
  assert.equal(await playPerksAllowed(true, "t", "id", "enforce", infra), true);
  assert.equal(await playPerksAllowed(true, "t", "id", "log", no), true);
  assert.equal(await playPerksAllowed(true, undefined, "id", "log", no), true);
});
