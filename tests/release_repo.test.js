// What scripts/release.js relies on in this repository: the files it changes, the script that
// changes them, the changelog it adds to and the workflow that runs it. Run with: bun test tests
import { expect, test } from "bun:test";
import { spawnSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { SETTINGS, TITLE, updateChangelog } from "../scripts/release.js";

const ROOT = path.resolve(import.meta.dir, "..");
const read = (file) => fs.readFileSync(path.join(ROOT, file), "utf8");
const WORKFLOW = read(".github/workflows/release.yml");
/** One job of release.yml, from its name to the next job. */
const job = (name) => new RegExp(`\\n  ${name}:\\n[\\s\\S]*?(?=\\n  [\\w-]+:\\n|$)`).exec(WORKFLOW)[0];

test("the settings are the ones this repository releases with", () => {
  expect(SETTINGS).toEqual({
    branch: "main",
    mode: "commit",
    files: ["app/build.gradle.kts", "README.md"],
    draft: false,
    alsoPatch: [],
    versionCode: true,
  });
  for (const file of SETTINGS.files) expect(fs.existsSync(path.join(ROOT, file))).toBe(true);
});

test("set_version.sh writes the version to every file in SETTINGS.files, and nothing else in them", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "set-version-"));
  try {
    for (const file of [...SETTINGS.files, "scripts/set_version.sh"]) {
      fs.mkdirSync(path.dirname(path.join(dir, file)), { recursive: true });
      fs.copyFileSync(path.join(ROOT, file), path.join(dir, file));
    }
    const done = spawnSync("scripts/set_version.sh", ["98.76.54"], { cwd: dir, encoding: "utf8" });
    expect([done.status, done.stderr]).toEqual([0, ""]);
    const stamped = { "app/build.gradle.kts": 'val appVersionName = "98.76.54"', "README.md": "`versionName` is `98.76.54`" };
    for (const file of SETTINGS.files) {
      const before = read(file).split("\n");
      const after = fs.readFileSync(path.join(dir, file), "utf8").split("\n");
      expect(after.length).toBe(before.length);
      const changed = after.filter((line, i) => line !== before[i]);
      expect(changed.length).toBe(1);
      expect(changed[0]).toContain(stamped[file]);
    }
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test("a release keeps every earlier entry of CHANGELOG.md", () => {
  const old = read("CHANGELOG.md");
  const entries = old.slice(old.search(/^#{1,2} \[?\d+\.\d+\.\d+/m));
  expect(entries.length).toBeGreaterThan(1000);
  const notes = "# [98.0.0](https://example.com) (2030-01-01)\n\n\n### Features\n\n* a\n";
  expect(updateChangelog(old, notes)).toBe(`${TITLE}\n\n${notes}\n${entries.trimEnd()}\n`);
});

test("the workflow plans, builds and tags the same commit, and installs no packages", () => {
  expect(job("plan")).toContain("run: bun scripts/release.js --plan\n");
  expect(job("tag")).toContain('run: bun scripts/release.js --expect "$EXPECTED_VERSION"\n');
  expect(job("tag")).toContain("EXPECTED_VERSION: ${{ needs.plan.outputs.version }}\n");
  expect(job("tag")).toContain("needs: [plan, build]\n");
  for (const name of ["plan", "build", "tag"]) expect(job(name)).toContain("ref: ${{ github.sha }}\n");
  expect(WORKFLOW).not.toMatch(/\bbunx\b|\bbun (install|add|x|i)\b|\b(npm|npx|pnpm|yarn|pip|uvx?) /);
  for (const gone of ["package.json", "bun.lock", ".releaserc.json"]) {
    expect(fs.existsSync(path.join(ROOT, gone))).toBe(false);
  }
});

test("only the sign job sees the signing key, and it runs no code from the repository or the build", () => {
  const { sherpa, build, sign } = Bun.YAML.parse(read(".github/workflows/android-build.yml")).jobs;
  expect(JSON.stringify([sherpa, build])).not.toContain("secrets");
  expect(WORKFLOW.match(/\bsecrets\b.*/g)).toEqual(["secrets: inherit"]);
  expect(JSON.stringify(sign)).toContain("secrets.UPLOAD_KEYSTORE_BASE64");
  expect(sign.if).toBe("inputs.release == true");
  expect(sign.permissions).toEqual({});
  expect(sign.steps.filter((step) => step.uses).map((step) => step.uses.replace(/@[0-9a-f]{40}$/, ""))).toEqual([
    "actions/download-artifact",
    "actions/upload-artifact",
  ]);
  expect(sign.steps.map((step) => step.run ?? "").join("\n")).not.toMatch(/gradle|\bbun\b|\bnpm\b|\bcurl\b|scripts\//);
});

test("the certificate check reads what old and new versions of apksigner print", () => {
  const { sign } = Bun.YAML.parse(read(".github/workflows/android-build.yml")).jobs;
  const line = sign.steps.flatMap((step) => (step.run ?? "").split("\n")).find((line) => line.startsWith("signers="));
  const signers = (certs) =>
    Bun.spawnSync(["bash", "-e", "-c", `${line}\necho "$signers"`], { env: { ...process.env, certs } }).stdout.toString().trim();
  // build-tools 36, then 37.
  expect(signers("Signer #1 certificate DN: CN=A\nSigner #1 certificate SHA-256 digest: aa\nSigner #1 certificate SHA-1 digest: bb")).toBe("aa");
  expect(signers("V2 Signer: certificate DN: CN=A\nV2 Signer: certificate SHA-256 digest: aa\nV2 Signer: certificate SHA-1 digest: bb")).toBe("aa");
  expect(signers("Signer #1 certificate SHA-256 digest: aa\nSigner #2 certificate SHA-256 digest: cc")).toBe("aa\ncc");
});

test("the step that reads the unsigned APK has no secrets", () => {
  const { sign } = Bun.YAML.parse(read(".github/workflows/android-build.yml")).jobs;
  const withKey = sign.steps.filter((step) => /secrets/.test(JSON.stringify(step)));
  expect(withKey.map((step) => step.name)).toEqual(["Sign the APK and check it"]);
  expect(withKey[0].run).not.toContain("aapt2");
});
