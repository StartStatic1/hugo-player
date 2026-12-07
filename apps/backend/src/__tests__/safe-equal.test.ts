import { test } from "node:test";
import assert from "node:assert/strict";
import { safeEqualSecret } from "../safe-equal.js";

test("safeEqualSecret", () => {
  assert.equal(safeEqualSecret("abc", "abc"), true);
  assert.equal(safeEqualSecret("abc", "abd"), false);
  assert.equal(safeEqualSecret("abc", "abcd"), false);
  assert.equal(safeEqualSecret("", ""), false);
  assert.equal(safeEqualSecret(undefined, "x"), false);
  assert.equal(safeEqualSecret("x", undefined), false);
});
