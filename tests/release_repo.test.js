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
  const { sherpa, build, test: tests, sign, ...others } = Bun.YAML.parse(read(".github/workflows/android-build.yml")).jobs;
  expect(others).toEqual({});
  expect(JSON.stringify([sherpa, build, tests])).not.toContain("secrets");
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

test("a release needs the unit tests and the build, and both are of the same version", () => {
  const { build, test: tests, sign } = Bun.YAML.parse(read(".github/workflows/android-build.yml")).jobs;
  expect(sign.needs).toEqual(["build", "test"]);
  expect(Bun.YAML.parse(WORKFLOW).jobs.tag.if).toBeUndefined();
  // Exactly these, so neither can be skipped or fail without failing its job.
  const step = (job, name) => job.steps.find((step) => step.name === name);
  const code = "-PversionCode=${{ steps.code.outputs.code }}";
  expect(step(tests, "Unit tests")).toEqual({ name: "Unit tests", run: `./gradlew testDebugUnitTest ${code}` });
  expect(step(build, "Build APK")).toEqual({ name: "Build APK", run: `./gradlew assembleRelease ${code}` });
  expect(step(build, "Rehearse the signing")).toEqual({
    name: "Rehearse the signing",
    if: "github.event_name == 'pull_request'",
    run: expect.stringContaining("bun scripts/rehearse_signing.js "),
  });
  expect(step(build, "Check the APK's wake word library")).toEqual({
    name: "Check the APK's wake word library",
    run: expect.stringMatching(/espeak[\s\S]*exit 1/),
  });
  for (const part of [build, tests]) {
    expect(part.if).toBeUndefined();
    expect(part["continue-on-error"]).toBeUndefined();
    expect(part.steps.find((step) => step.name === "Stamp the release version").if).toBe("env.IS_RELEASE == 'true'");
    // Refuses a library with espeak-ng or without 16 KB alignment.
    const { env, ...install } = step(part, "Install wake word files");
    expect(install).toEqual({ name: "Install wake word files", run: "scripts/fetch_sherpa.sh" });
    expect(part.env).toEqual({ IS_RELEASE: "${{ inputs.release == true }}" });
  }
});

test("the Gradle cache's name changes with the build files, but not with the version, and only main saves it", () => {
  const { build, test: tests } = Bun.YAML.parse(read(".github/workflows/android-build.yml")).jobs;
  const names = (job) => job.steps.map((step) => step.name);
  for (const part of [build, tests]) {
    expect(part.steps.find((step) => step.name === "Set up Gradle").with).toEqual({ "cache-provider": "external" });
    const [restore, save, ...others] = part.steps.filter((step) => step.uses?.startsWith("actions/cache") && step.with.path.includes(".gradle"));
    expect(others).toEqual([]);
    expect(restore.uses).toStartWith("actions/cache/restore@");
    expect(restore.with["restore-keys"]).toBe("${{ github.ref != 'refs/heads/main' && steps.gradle-key.outputs.prefix || '' }}");
    expect(save.uses).toStartWith("actions/cache/save@");
    expect([save.if]).toEqual(["github.ref == 'refs/heads/main' && steps.gradle-restore.outputs.cache-hit != 'true'"]);
    expect(names(part).indexOf("Name the Gradle cache")).toBeLessThan(names(part).indexOf("Stamp the release version"));
  }
  const { run } = build.steps.find((step) => step.id === "gradle-key");
  const tracked = Bun.spawnSync(["git", "ls-files", "*.gradle", "*.gradle.kts", "*gradle.properties", "*gradle-wrapper.properties", "*.versions.toml"], { cwd: ROOT });
  const files = tracked.stdout.toString().trim().split("\n");
  expect(files).toContain("app/build.gradle.kts");
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "gradle-key-"));
  try {
    for (const file of files) {
      fs.mkdirSync(path.dirname(path.join(dir, file)), { recursive: true });
      fs.copyFileSync(path.join(ROOT, file), path.join(dir, file));
    }
    const output = path.join(dir, "output");
    const key = () => {
      fs.writeFileSync(output, "");
      const env = { PATH: process.env.PATH, GITHUB_JOB: "build", RUNNER_OS: "Linux", GITHUB_OUTPUT: output };
      expect(Bun.spawnSync(["bash", "-e", "-c", run], { cwd: dir, env }).exitCode).toBe(0);
      return /^key=(gradle-v1-build-Linux-[0-9a-f]{16})$/m.exec(fs.readFileSync(output, "utf8"))[1];
    };
    const before = key();
    const gradle = path.join(dir, "app/build.gradle.kts");
    const stamped = fs.readFileSync(gradle, "utf8").replace(/appVersionName = "[^"]+"/, 'appVersionName = "98.76.54"');
    expect(stamped).toContain('"98.76.54"');
    fs.writeFileSync(gradle, stamped);
    expect(key()).toBe(before);
    const seen = new Set([before]);
    for (const file of files) {
      fs.appendFileSync(path.join(dir, file), "\n# changed\n");
      seen.add(key());
    }
    expect(seen.size).toBe(files.length + 1);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
