// Runs the real "sign" job's shell on an APK this build just made, with a key made up on the
// spot. The signing job itself only runs in a release, where a change in the runner's Android
// or Java tools would otherwise be noticed too late. It also hands the steps values they must
// refuse. Usage: bun scripts/rehearse_signing.js <apk>
import fs from "node:fs";
import os from "node:os";
import path from "node:path";

const WORKFLOW = ".github/workflows/android-build.yml";
const apk = path.resolve(process.argv[2]);
const dir = fs.mkdtempSync(path.join(os.tmpdir(), "rehearse-signing-"));
// On GitHub's machines, the image's own Java as in the sign job, not the one setup-java put in
// front for Gradle. The desktop VM has only its own JDK 21.
const javaHome = process.env.IMAGE_JAVA_HOME || process.env.JAVA_HOME || path.resolve(fs.realpathSync(Bun.which("java")), "../..");
const keytool = path.join(javaHome, "bin", "keytool");
const run = (cmd, options = {}) => {
  const done = Bun.spawnSync(cmd, { cwd: dir, stderr: "inherit", ...options });
  if (done.exitCode !== 0) throw new Error(`${cmd[0]} failed with exit code ${done.exitCode}`);
  return done.stdout;
};

try {
  const key = path.join(dir, "throwaway.jks");
  const store = ["-keystore", key, "-storepass", "throwaway", "-alias", "throwaway"];
  run([keytool, "-genkeypair", ...store, "-keypass", "throwaway", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=Throwaway"]);
  const cert = new Bun.CryptoHasher("sha256").update(run([keytool, "-exportcert", ...store])).digest("hex");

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
  const start = (step, changed = {}) => {
    // Each step gets the variables the workflow gives it, so a missing one fails here too.
    const env = { PATH: `${javaHome}/bin:${process.env.PATH}`, HOME: process.env.HOME, JAVA_HOME: javaHome, ANDROID_HOME: process.env.ANDROID_HOME, RUNNER_TEMP: dir, GITHUB_OUTPUT: output };
    for (const [name, value] of Object.entries(step.env ?? {})) env[name] = { ...values, ...changed }[name] ?? value;
    return { cmd: ["bash", "-e", "-c", step.run], env };
  };
  // The reason is checked as well: a step that fails for another one proves nothing.
  const refuses = (step, changed, reason) => {
    const { cmd, env } = start(step, changed);
    const done = Bun.spawnSync(cmd, { cwd: dir, env });
    if (done.exitCode === 0 || !done.stdout.toString().includes(reason)) {
      throw new Error(`"${step.name}" did not refuse ${Object.keys(changed)}: ${done.stdout}${done.stderr}`);
    }
    fs.rmSync(path.join(dir, "dist"), { recursive: true, force: true });
  };
  const steps = sign.steps.filter((step) => step.run);
  if (steps.length !== 2) throw new Error("The sign job no longer has two script steps: change this rehearsal with it.");
  const [check, signing] = steps;
  fs.copyFileSync(apk, path.join(dir, "in", "voice-relay-v9.9.9.apk"));
  refuses(check, { VERSION_NAME: "9.9.9" }, "The APK is not ");
  refuses(check, { VERSION_CODE: "999999999" }, "The APK is not ");
  refuses(check, { PACKAGE: "com.example.other" }, "The APK is not ");
  refuses(signing, { CERT_SHA256: "0".repeat(64) }, "Signed with an unexpected certificate");
  refuses(signing, { UPLOAD_KEYSTORE_BASE64: "" }, "UPLOAD_KEYSTORE_BASE64 is not set");
  for (const step of [check, signing]) {
    const { cmd, env } = start(step);
    run(cmd, { env, stdout: "inherit" });
  }
  const java = /^JAVA_VERSION="(.*)"$/m.exec(fs.readFileSync(path.join(javaHome, "release"), "utf8"))?.[1] ?? "unknown";
  console.log(`Signing works on this runner (build-tools ${path.basename(path.dirname(aapt2))}, Java ${java}): ${fs.readFileSync(output, "utf8").trim()}`);
} finally {
  fs.rmSync(dir, { recursive: true, force: true });
}
