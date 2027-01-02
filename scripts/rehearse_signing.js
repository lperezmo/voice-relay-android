// Runs the real "sign" job's shell on an APK this build just made, with a key made up on the
// spot. The signing job itself only runs in a release, where a change in the runner's Android
// tools would otherwise be noticed too late. Usage: bun scripts/rehearse_signing.js <apk>
import fs from "node:fs";
import os from "node:os";
import path from "node:path";

const WORKFLOW = ".github/workflows/android-build.yml";
const apk = path.resolve(process.argv[2]);
const dir = fs.mkdtempSync(path.join(os.tmpdir(), "rehearse-signing-"));
const run = (cmd, options = {}) => {
  const done = Bun.spawnSync(cmd, { cwd: dir, stderr: "inherit", ...options });
  if (done.exitCode !== 0) throw new Error(`${cmd[0]} failed with exit code ${done.exitCode}`);
  return done.stdout;
};

try {
  const key = path.join(dir, "throwaway.jks");
  const store = ["-keystore", key, "-storepass", "throwaway", "-alias", "throwaway"];
  run(["keytool", "-genkeypair", ...store, "-keypass", "throwaway", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=Throwaway"]);
  const cert = new Bun.CryptoHasher("sha256").update(run(["keytool", "-exportcert", ...store])).digest("hex");

  const tools = fs.readdirSync(path.join(process.env.ANDROID_HOME, "build-tools")).filter((v) => /^[0-9.]+$/.test(v));
  const aapt2 = path.join(process.env.ANDROID_HOME, "build-tools", tools.sort(Bun.semver.order).at(-1), "aapt2");
  const badging = run([aapt2, "dump", "badging", apk]).toString();
  const [, code, version] = /versionCode='(\d+)' versionName='([^']+)'/.exec(badging);

  const { sign } = Bun.YAML.parse(fs.readFileSync(path.resolve(import.meta.dir, "..", WORKFLOW), "utf8")).jobs;
  const output = path.join(dir, "output");
  const values = {
    UPLOAD_KEYSTORE_BASE64: fs.readFileSync(key).toString("base64"),
    KEYSTORE_PASSWORD: "throwaway",
    KEY_ALIAS: "throwaway",
    KEY_PASSWORD: "throwaway",
    CERT_SHA256: cert,
    VERSION_NAME: version,
    VERSION_CODE: code,
  };
  fs.mkdirSync(path.join(dir, "in"));
  fs.copyFileSync(apk, path.join(dir, "in", `voice-relay-v${version}.apk`));
  for (const notice of ["NOTICE", "THIRD_PARTY_NOTICES.md"]) fs.copyFileSync(path.resolve(import.meta.dir, "..", notice), path.join(dir, "in", notice));
  for (const step of sign.steps.filter((step) => step.run)) {
    // Each step gets the variables the workflow gives it, so a missing one fails here too.
    const env = { PATH: process.env.PATH, HOME: process.env.HOME, ANDROID_HOME: process.env.ANDROID_HOME, RUNNER_TEMP: dir, GITHUB_OUTPUT: output };
    if (process.env.JAVA_HOME) env.JAVA_HOME = process.env.JAVA_HOME;
    for (const [name, value] of Object.entries(step.env ?? {})) env[name] = values[name] ?? value;
    run(["bash", "-e", "-c", step.run], { env, stdout: "inherit" });
  }
  console.log(`Signing works on this runner (${path.basename(path.dirname(aapt2))}): ${fs.readFileSync(output, "utf8").trim()}`);
} finally {
  fs.rmSync(dir, { recursive: true, force: true });
}
