import { test } from "node:test";
import assert from "node:assert/strict";
import { backfillExisting, decideTrial, hashAndroidId, ipCapsForClient, isPlayStoreBuild, looksLikeSamsungTvApp, newDeviceTrial, normalizeAndroidId, trialDaysForBuild, DEFAULT_MAX_DEVICES_PER_IP, DEFAULT_MAX_TRIALS_PER_IP, PLAY_STORE_TRIAL_DAYS, SAMSUNG_TV_MAX_DEVICES_PER_IP, SAMSUNG_TV_MAX_TRIALS_PER_IP, type TrialDevice, type TrialLedger } from "../trial-ledger.js";

const now = new Date("2026-10-26T12:00:00.000Z");
const SSAID = "3f2a9c41b7d0e8a5";

test("ANDROID_ID novo: teste liberado e registrado", () => {
  const ledger: TrialLedger = {};
  const d = decideTrial(SSAID, ledger);
  assert.equal(d.kind, "granted");
  const r = newDeviceTrial(d, "02:AA:00:00:00:01", now, 7, ledger);
  assert.equal(r.license.type, "trial");
  assert.equal(r.license.expiresAt, "2026-11-02T12:00:00.000Z");
  assert.equal(ledger[hashAndroidId(SSAID)].deviceId, "02:AA:00:00:00:01");
  assert.equal(r.trialFlag, undefined);
});

test("mesmo ANDROID_ID depois de reinstalar (ID/Key novos): teste recusado", () => {
  const ledger: TrialLedger = {};
  newDeviceTrial(decideTrial(SSAID, ledger), "02:AA:00:00:00:01", now, 7, ledger);
  const d = decideTrial(SSAID.toUpperCase(), ledger);
  assert.equal(d.kind, "denied");
  const r = newDeviceTrial(d, "02:BB:00:00:00:02", now, 7, ledger);
  assert.equal(r.license.type, "expired");
  assert.equal(r.trialDenied?.reason, "trial_already_used");
  assert.equal(r.trialDenied?.firstDeviceId, "02:AA:00:00:00:01");
  assert.equal(Object.keys(ledger).length, 1); // o registro não muda
});

test("ANDROID_ID nulo/falso/app antigo: sem teste (pendente); TV/web (allowUnverified) libera e marca", () => {
  for (const [raw, flag, pend] of [[null, "no_android_id", "no_android_id"], ["", "no_android_id", "no_android_id"], ["9774d56d682e549c", "invalid_android_id", "no_android_id"], ["0000000000000000", "invalid_android_id", "no_android_id"], [undefined, "old_app", "update_required"]] as const) {
    const ledger: TrialLedger = {};
    const d = decideTrial(raw, ledger);
    assert.equal(d.kind, "unverified");
    const r = newDeviceTrial(d, "02:CC:00:00:00:03", now, 7, ledger);
    assert.equal(r.license.type, "expired");
    assert.equal(r.trialPending, pend);
    assert.equal(r.trialFlag, flag);
    const tv = newDeviceTrial(d, "02:CC:00:00:00:04", now, 7, ledger, { allowUnverified: true });
    assert.equal(tv.license.type, "trial");
    assert.equal(tv.trialFlag, flag);
    assert.equal(Object.keys(ledger).length, 0);
  }
});

test("IP no limite: teste pendente (ip_limit) e não grava o registro", () => {
  const ledger: TrialLedger = {};
  const r = newDeviceTrial(decideTrial(SSAID, ledger), "02:DD:00:00:00:01", now, 7, ledger, { ipLimited: true });
  assert.equal(r.license.type, "expired");
  assert.equal(r.trialPending, "ip_limit");
  assert.equal(Object.keys(ledger).length, 0);
});

test("aparelho pago não muda; testes antigos continuam valendo e entram no registro", () => {
  const ledger: TrialLedger = {};
  const paid: TrialDevice = { deviceId: "02:DD:00:00:00:04", license: { type: "premium", plan: "lifetime", expiresAt: null } };
  assert.equal(backfillExisting(paid, "aaaabbbbccccdddd", ledger, now), true);
  assert.deepEqual(paid.license, { type: "premium", plan: "lifetime", expiresAt: null });
  assert.equal(Object.keys(ledger).length, 0); // pago não "gasta" teste

  const oldTrial: TrialDevice = { deviceId: "02:EE:00:00:00:05", license: { type: "trial", plan: "trial", expiresAt: "2026-10-30T00:00:00.000Z" }, trialFlag: "old_app" };
  backfillExisting(oldTrial, SSAID, ledger, now);
  assert.deepEqual(oldTrial.license, { type: "trial", plan: "trial", expiresAt: "2026-10-30T00:00:00.000Z" });
  assert.equal(oldTrial.trialFlag, undefined);
  // reinstalação desse aparelho agora não ganha outro teste
  assert.equal(decideTrial(SSAID, ledger).kind, "denied");
  // aparelho pago com o mesmo ANDROID_ID de quem já usou teste: continua pago
  assert.equal(paid.license.type, "premium");
});

test("app antigo com atualização obrigatória: teste pendente até mandar o ANDROID_ID", async () => {
  const { pendingOldAppTrial, resolvePendingTrial } = await import("../trial-ledger.js");
  const ledger: TrialLedger = {};
  // 1º aparelho: app antigo → pendente, sem acesso
  const p = pendingOldAppTrial(now);
  const dev: TrialDevice & { trialPending?: string } = { deviceId: "02:FF:00:00:00:06", ...p };
  assert.equal(dev.license.type, "expired");
  // atualizou e mandou ANDROID_ID novo → ganha o teste
  assert.equal(resolvePendingTrial(dev, SSAID, ledger, now, 7), true);
  assert.equal(dev.license.type, "trial");
  assert.equal(dev.trialPending, undefined);
  // outro aparelho pendente com o MESMO ANDROID_ID → recusado
  const dev2: TrialDevice & { trialPending?: string } = { deviceId: "02:FF:00:00:00:07", ...pendingOldAppTrial(now) };
  resolvePendingTrial(dev2, SSAID, ledger, now, 7);
  assert.equal(dev2.license.type, "expired");
  assert.equal(dev2.trialDenied?.reason, "trial_already_used");
  // sem o campo (ainda app antigo) → continua pendente
  const dev3: TrialDevice & { trialPending?: string } = { deviceId: "02:FF:00:00:00:08", ...pendingOldAppTrial(now) };
  assert.equal(resolvePendingTrial(dev3, undefined, ledger, now, 7), false);
  assert.equal(dev3.trialPending, "update_required");
});

test("cadastro pelo site: sem teste; o teste nasce no 1º uso do app (com trava por ANDROID_ID)", async () => {
  const { webPendingTrial, resolvePendingTrial, hashAndroidId } = await import("../trial-ledger.js");
  const now = new Date("2026-10-27T12:00:00Z");
  const ledger: Record<string, any> = {};
  const web: any = { deviceId: "AA:BB:CC:DD:EE:01", ...webPendingTrial(now) };
  assert.equal(web.license.type, "expired");
  assert.equal(web.trialPending, "app_first_use");
  // site de novo (sem ANDROID_ID): continua sem teste
  assert.equal(resolvePendingTrial(web, undefined, ledger, now, 7), false);
  assert.equal(web.license.type, "expired");
  // app abre com ANDROID_ID novo: ganha o teste
  assert.equal(resolvePendingTrial(web, "1a2b3c4d5e6f7a8b", ledger, now, 7), true);
  assert.equal(web.license.type, "trial");
  assert.equal(web.trialPending, undefined);
  // outro cadastro pelo site aberto no MESMO aparelho físico: teste negado
  ledger[hashAndroidId("1a2b3c4d5e6f7a8b")] ??= { deviceId: web.deviceId, at: now.toISOString(), source: "register" };
  const web2: any = { deviceId: "AA:BB:CC:DD:EE:02", ...webPendingTrial(now) };
  resolvePendingTrial(web2, "1a2b3c4d5e6f7a8b", ledger, now, 7);
  assert.equal(web2.license.type, "expired");
  assert.ok(web2.trialDenied);
});

test("isPlayStoreBuild: só a build nova da Play (>= 0.5.69-play ou pacote com.hugoplayer.app)", () => {
  assert.equal(isPlayStoreBuild("0.5.69-play"), true);
  assert.equal(isPlayStoreBuild("  0.5.69-PLAY  "), true);
  assert.equal(isPlayStoreBuild("0.5.70-play"), true);
  assert.equal(isPlayStoreBuild("1.0.0-play"), true);
  assert.equal(isPlayStoreBuild("0.5.64-play"), false); // build antiga com.hugo.player.play
  assert.equal(isPlayStoreBuild("0.5.68-play"), false);
  assert.equal(isPlayStoreBuild("0.5.69"), false);
  assert.equal(isPlayStoreBuild("0.5.69-play-debug"), false);
  assert.equal(isPlayStoreBuild(""), false);
  assert.equal(isPlayStoreBuild(undefined), false);
  assert.equal(isPlayStoreBuild(null), false);
  // package name, quando o app mandar, manda na decisão
  assert.equal(isPlayStoreBuild("0.5.64-play", "com.hugoplayer.app"), true);
  assert.equal(isPlayStoreBuild("0.5.69-play", "com.hugo.player.play"), false);
  assert.equal(isPlayStoreBuild("0.5.69", "com.hugoplayer.app"), true);
  assert.equal(trialDaysForBuild("0.5.70-play"), PLAY_STORE_TRIAL_DAYS);
  assert.equal(trialDaysForBuild("0.5.64-play"), 7);
  assert.equal(trialDaysForBuild("0.5.69"), 7);
  const thirty = newDeviceTrial(decideTrial("c1b2c3d4e5f60718", {}), "02:P1:00:00:00:09", now, trialDaysForBuild("0.5.70-play"), {});
  assert.equal(thirty.license.type, "trial");
  assert.equal(thirty.license.expiresAt, "2026-11-25T12:00:00.000Z");
});

test("build da Play com IP no limite: isenção é na policy (ipLimited=false); se a policy marcar, a trava continua", () => {
  const ledger: TrialLedger = {};
  const granted = newDeviceTrial(decideTrial("a1b2c3d4e5f60718", ledger), "02:P1:00:00:00:01", now, 7, ledger, { ipLimited: false });
  assert.equal(granted.license.type, "trial");
  assert.equal(granted.trialPending, undefined);
  const blocked = newDeviceTrial(decideTrial("b1b2c3d4e5f60718", ledger), "02:P1:00:00:00:02", now, 7, ledger, { ipLimited: true });
  assert.equal(blocked.license.type, "expired");
  assert.equal(blocked.trialPending, "ip_limit");
});

test("app Tizen Samsung: teto de IP sobe para 5/5; demais plataformas e um spoof de platform ficam no padrão", () => {
  assert.equal(looksLikeSamsungTvApp("samsung-tv", "1.0.1"), true);
  assert.equal(looksLikeSamsungTvApp("samsung-tv", "1.0.0"), true);
  assert.equal(looksLikeSamsungTvApp("samsung-tv", "1.0.2"), true);
  assert.equal(looksLikeSamsungTvApp("samsung-tv", undefined, "HugoPlyQNS.HugoPlayer"), true);
  assert.equal(looksLikeSamsungTvApp("samsung-tv"), false);
  assert.equal(looksLikeSamsungTvApp("samsung-tv", "0.5.72"), false);
  assert.equal(looksLikeSamsungTvApp("samsung-tv", "1.0.1-play"), false);
  assert.equal(looksLikeSamsungTvApp("lg-tv", "1.0.1"), false);
  assert.equal(looksLikeSamsungTvApp("smarttv-web", "1.0.1"), false);
  assert.equal(looksLikeSamsungTvApp("android", "1.0.1"), false);
  assert.equal(looksLikeSamsungTvApp("Samsung-TV", "1.0.1"), false);
  const samsung = ipCapsForClient("samsung-tv", "1.0.1");
  assert.equal(samsung.maxDevices, SAMSUNG_TV_MAX_DEVICES_PER_IP);
  assert.equal(samsung.maxTrials, SAMSUNG_TV_MAX_TRIALS_PER_IP);
  assert.equal(samsung.maxTrials, 5);
  const spoof = ipCapsForClient("samsung-tv", "spoof");
  assert.equal(spoof.maxDevices, DEFAULT_MAX_DEVICES_PER_IP);
  assert.equal(spoof.maxTrials, DEFAULT_MAX_TRIALS_PER_IP);
  const lg = ipCapsForClient("lg-tv", "1.0.1");
  assert.equal(lg.maxTrials, DEFAULT_MAX_TRIALS_PER_IP);
  const android = ipCapsForClient("android", "0.5.72");
  assert.equal(android.maxTrials, 1);
  assert.equal(android.maxDevices, 3);
  // o teto maior ainda bloqueia no 6º teste (não é ilimitado)
  const sixthLimited = 6 >= ipCapsForClient("samsung-tv", "1.0.1").maxTrials;
  assert.equal(sixthLimited, true);
  const fifthOk = 4 >= ipCapsForClient("samsung-tv", "1.0.1").maxTrials;
  assert.equal(fifthOk, false);
});
