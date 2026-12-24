// Decides the next version from the commits on the release branch and releases it. No packages:
// bun, git and gh are all it needs. The same file serves several repositories; only SETTINGS differs.
//
//   fix: or perf:  ->  patch      feat:  ->  minor      type!: or a BREAKING CHANGE: line  ->  major
//
// A revert made with git or GitHub's Revert button ("This reverts commit ...") is a patch, unless
// what it takes back was never released: then the two cancel out. Anything else (docs, ci,
// chore...) releases nothing, unless SETTINGS.alsoPatch names it. When there is something to release:
//   mode "commit"  writes the notes to CHANGELOG.md and the version to SETTINGS.files, commits them as
//                  "chore(release): X [skip ci]", and pushes that commit and the tag vX together
//   mode "tag"     changes no file: it tags the commit it runs on
// Then it creates the GitHub release with the notes (a draft if SETTINGS.draft) and hands the
// version to the workflow as step outputs.
//
// If the branch has moved on since this commit it releases nothing and says so: the run for the
// newer commit releases both. Nothing is pushed before the tag, so a failure up to there leaves
// nothing to undo.
//
// Usage, from the repo root with full history and tags:
//   bun scripts/release.js --dry-run     say what would be released and change nothing
//   bun scripts/release.js --plan        the same, and hand the planned version to the workflow
//   bun scripts/release.js               release; only the release workflow on the branch may do this
//   bun scripts/release.js --expect X    release, but only if the version comes out as X
import { spawnSync } from "node:child_process";
import fs from "node:fs";

export const SETTINGS = {
  branch: "main",
  mode: "commit", // "commit" or "tag"
  files: ["app/build.gradle.kts", "README.md"], // what scripts/set_version.sh changes; mode "commit" only
  draft: false, // true when a later job attaches the APK and publishes the release
  alsoPatch: [], // commit types that make a patch besides fix and perf
  versionCode: true, // scripts/version_code.sh works out the Play versionCode and refuses bad versions
};

const HEADER = /^(\w*)(?:\((.*)\))?(!)?: (.*)$/;
// "BREAKING CHANGE" or "BREAKING-CHANGE" starting a line of the body, also in a "* " list as a
// squash merge writes it; what follows, up to the next empty line, is the note.
const BREAKING_FOOTER = /^[\s|*]*BREAKING[ -]CHANGE(?:[:\s]+|$)((?:.*\S.*(?:\n|$))*)/im;
// What git and GitHub's Revert button write. A bare "revert: x" names no commit and is not one.
const REVERT = /^(?:Revert|revert:)\s"?([\s\S]+?)"?\s*This reverts commit (\w{7,40})\./i;
const SKIP = /\[(skip release|release skip)\]/i;
const SECTIONS = { feat: "Features", fix: "Bug Fixes", perf: "Performance Improvements", revert: "Reverts" };
const BUMPS = {
  feat: "minor", fix: "patch", perf: "patch", ...Object.fromEntries(SETTINGS.alsoPatch.map((type) => [type, "patch"])),
};
const LEVELS = ["patch", "minor", "major"];
export const TITLE = `# Changelog\n\nWritten by scripts/release.js from the commits on \`${SETTINGS.branch}\`. Do not edit by hand.`;

/** A commit as { hash, subject, body } becomes what it means for a release, or null if it has no say. */
export function parseCommit({ hash, subject, body = "" }) {
  if (SKIP.test(`${subject}\n${body}`)) return null;
  const revert = REVERT.exec(`${subject}\n\n${body}`);
  const header = HEADER.exec(subject);
  const footer = BREAKING_FOOTER.exec(body);
  if (!revert && !header && !footer) return null;

  let type = "", scope = "", text = subject, reverts = "";
  if (revert) {
    [type, text, reverts] = ["revert", revert[1].trim().split("\n")[0], revert[2]];
  } else if (header) {
    [type, scope, text] = [header[1].toLowerCase(), header[2] || "", header[4]];
  }
  // A breaking change counts whether or not its note says anything.
  const isBreaking = Boolean(footer || (header && header[3]));
  const breaking = isBreaking ? (footer && footer[1].trim().replace(/\s*\n\s*/g, " ")) || text : "";
  const level = isBreaking ? "major" : revert ? "patch" : Object.hasOwn(BUMPS, type) ? BUMPS[type] : null;
  return { hash, type, scope, text, breaking, level, reverts };
}

/** Without any commit that is taken back again before it was ever released, and without its revert. */
export function withoutUndone(commits) {
  const undone = new Set();
  for (const revert of commits.filter((c) => c.reverts)) {
    const target = commits.find((c) => c.hash.startsWith(revert.reverts) && !undone.has(c.hash));
    if (target) undone.add(target.hash).add(revert.hash);
  }
  return commits.filter((c) => !undone.has(c.hash));
}

/** The highest vX.Y.Z among the tag names, as [major, minor, patch], or null. */
export function latestVersion(tags) {
  const versions = tags
    .map((tag) => /^v(\d+)\.(\d+)\.(\d+)$/.exec(tag))
    .filter(Boolean)
    .map((m) => m.slice(1).map(Number));
  versions.sort((a, b) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2]);
  return versions.pop() || null;
}

/** What the parsed commits add up to: "major", "minor", "patch" or null. */
export function bumpFor(commits) {
  const top = Math.max(-1, ...commits.map((c) => LEVELS.indexOf(c.level)));
  return top < 0 ? null : LEVELS[top];
}

/** The version after `last` for a bump. The first release is always 1.0.0. */
export function nextVersion(last, bump) {
  if (!last) return "1.0.0";
  const [major, minor, patch] = last;
  if (bump === "major") return `${major + 1}.0.0`;
  if (bump === "minor") return `${major}.${minor + 1}.0`;
  return `${major}.${minor}.${patch + 1}`;
}

/** The notes for one version, in the layout CHANGELOG.md has always had. */
export function renderNotes({ version, previous, bump, commits, repoUrl, date }) {
  const link = (text) => text.replace(/#(\d+)/g, `[#$1](${repoUrl}/issues/$1)`);
  const mark = previous && bump === "patch" ? "##" : "#";
  const name = previous ? `[${version}](${repoUrl}/compare/v${previous}...v${version})` : version;
  const parts = [];
  for (const title of Object.values(SECTIONS).sort()) {
    const lines = commits
      .filter((c) => SECTIONS[c.type] === title)
      .sort((a, b) => a.scope.localeCompare(b.scope) || a.text.localeCompare(b.text))
      .map((c) => {
        const scope = c.scope ? `**${c.scope}:** ` : "";
        return `* ${scope}${link(c.text)} ([${c.hash.slice(0, 7)}](${repoUrl}/commit/${c.hash}))`;
      });
    if (lines.length) parts.push(`\n### ${title}\n\n${lines.join("\n")}\n`);
  }
  const breaking = commits.filter((c) => c.breaking).map((c) => `* ${link(c.breaking)}`);
  if (breaking.length) parts.push(`\n### BREAKING CHANGES\n\n${breaking.join("\n")}\n`);
  return `${mark} ${name} (${date})\n\n${parts.join("\n")}`;
}

/** CHANGELOG.md with the notes put above every earlier version. */
export function updateChangelog(old, notes) {
  const first = /^#{1,2} \[?\d+\.\d+\.\d+/m.exec(old);
  const earlier = first ? old.slice(first.index).trimEnd() + "\n" : "";
  return `${TITLE}\n\n${notes}${earlier ? "\n" + earlier : ""}`;
}

function run(command, args, { input, allowFailure = false } = {}) {
  const done = spawnSync(command, args, { input, encoding: "utf8", stdio: ["pipe", "pipe", "inherit"] });
  if (done.error) throw done.error;
  if (done.status !== 0 && !allowFailure) {
    throw new Error(`${command} ${args.join(" ")} failed (exit ${done.status})`);
  }
  return { ok: done.status === 0, out: done.stdout.trim() };
}

const git = (...args) => run("git", args).out;

/** Every commit on HEAD that is not in the last release, newest first. */
function commitsSince(tag) {
  const range = tag ? [`${tag}..HEAD`] : ["HEAD"];
  const out = git("log", "--format=%H%x1f%s%x1f%b%x1e", ...range);
  return out
    .split("\x1e")
    .map((record) => record.replace(/^\n/, ""))
    .filter(Boolean)
    .map((record) => {
      const [hash, subject, body] = record.split("\x1f");
      return { hash, subject, body };
    });
}

function repoUrl() {
  if (process.env.GITHUB_REPOSITORY) {
    return `${process.env.GITHUB_SERVER_URL || "https://github.com"}/${process.env.GITHUB_REPOSITORY}`;
  }
  return git("remote", "get-url", "origin")
    .replace(/^git@([^:]+):/, "https://$1/")
    .replace(/\.git$/, "");
}

/** What to release from HEAD. `redo` works out an existing version again, as if it had no tag yet. */
export function plan({ date = new Date().toISOString().slice(0, 10), redo = null } = {}) {
  const tags = git("tag", "--merged", "HEAD", "--list", "v*").split("\n");
  const last = latestVersion(tags.filter((tag) => tag !== `v${redo}`));
  const previous = last ? last.join(".") : null;
  const commits = withoutUndone(commitsSince(previous && `v${previous}`).map(parseCommit).filter(Boolean));
  const bump = bumpFor(commits);
  if (!bump) return { previous, version: null };
  const version = nextVersion(last, bump);
  const notes = renderNotes({ version, previous, bump, commits, repoUrl: repoUrl(), date });
  return { previous, version, bump, notes };
}

/** Hands values to the workflow as outputs of the step that runs this. */
function report(values) {
  if (!process.env.GITHUB_OUTPUT) return;
  const lines = Object.entries(values).map(([name, value]) => `${name}=${value}\n`);
  fs.appendFileSync(process.env.GITHUB_OUTPUT, lines.join(""));
}

/** What the workflow needs to know about a version. A version with no valid code stops here. */
function describeVersion(version) {
  const code = SETTINGS.versionCode ? { version_code: run("scripts/version_code.sh", [version]).out } : {};
  return { version, tag: `v${version}`, ...code };
}

function readArguments(argv) {
  const options = { dryRun: false, plan: false, expect: null };
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === "--dry-run") options.dryRun = true;
    else if (argv[i] === "--plan") options.dryRun = options.plan = true;
    else if (argv[i] === "--expect" && /^\d+\.\d+\.\d+$/.test(argv[i + 1] ?? "")) options.expect = argv[++i];
    else throw new Error(`cannot use argument "${argv[i]}". Known: --dry-run, --plan, --expect X.Y.Z`);
  }
  return options;
}

function createRelease(version, notes) {
  const args = ["release", "create", `v${version}`, "--verify-tag", "--title", `v${version}`, "--notes-file", "-"];
  if (SETTINGS.draft) args.push("--draft");
  return run("gh", args, { input: notes, allowFailure: true }).ok;
}

function commitVersion(version, notes) {
  fs.writeFileSync("CHANGELOG.md", updateChangelog(fs.readFileSync("CHANGELOG.md", "utf8"), notes));
  run("scripts/set_version.sh", [version]);
  git("add", "CHANGELOG.md", ...SETTINGS.files);
  run(
    "git",
    [
      "-c", "user.name=github-actions[bot]",
      "-c", "user.email=41898282+github-actions[bot]@users.noreply.github.com",
      "commit", "--quiet", "--cleanup=whitespace", "-F", "-",
    ],
    { input: `chore(release): ${version} [skip ci]\n\n${notes}` },
  );
}

function main(argv) {
  const { dryRun, plan: planOnly, expect } = readArguments(argv);
  const { branch } = SETTINGS;
  // A release pushes to the branch. Nothing but the release workflow, running for it, may do that.
  if (!dryRun && !(process.env.GITHUB_ACTIONS === "true" && process.env.GITHUB_REF === `refs/heads/${branch}`)) {
    throw new Error(`only the release workflow on ${branch} makes a release. To see what it would do: --dry-run`);
  }
  const { previous, version, bump, notes } = plan();
  const since = previous ? `since v${previous}` : "yet";
  if (!version) {
    console.log(`release.js: nothing that changes the app ${since}, so there is nothing to release.`);
    if (!dryRun && SETTINGS.mode === "tag") resume(previous);
    return;
  }
  console.log(`release.js: ${bump} release, ${previous ? `v${previous} -> ` : ""}v${version}\n\n${notes}`);

  // Before anything is written: a version that cannot be built is never tagged.
  const outputs = describeVersion(version);
  if (expect && expect !== version) throw new Error(`expected v${expect}, but the commits now make v${version}.`);
  if (git("tag", "--list", `v${version}`)) throw new Error(`v${version} is already tagged, on another commit.`);
  if (planOnly) report({ release: "true", ...outputs });
  if (dryRun) {
    console.log("release.js: dry run, nothing was changed.");
    return;
  }

  const tip = git("ls-remote", "origin", `refs/heads/${branch}`).split(/\s/)[0];
  if (tip !== git("rev-parse", "HEAD")) {
    console.log(`::notice::${branch} has moved on to ${tip.slice(0, 7)}; the run for that commit releases this too.`);
    return;
  }

  if (SETTINGS.mode === "commit") commitVersion(version, notes);
  git("tag", `v${version}`);
  // Together or not at all. In mode "tag" the branch is already there, and naming it makes the
  // push fail, tag and all, if someone else pushed in the meantime.
  git("push", "--atomic", "origin", `HEAD:refs/heads/${branch}`, `refs/tags/v${version}`);

  if (!createRelease(version, notes)) {
    // The next job uploads to the draft, so without it the run must stop. Running it again
    // finds the tag and writes the draft (resume, below).
    if (SETTINGS.draft) throw new Error(`v${version} is tagged, but its GitHub release could not be written. Re-run this job.`);
    console.log(`::warning::v${version} is tagged, but its GitHub release could not be written here.`);
  }
  report({ published: "true", ...outputs });
}

/** A run started again on a commit that is already tagged: finish that release instead of doing nothing. */
function resume(version) {
  if (!version || git("rev-parse", `v${version}^{commit}`) !== git("rev-parse", "HEAD")) return;
  if (!run("gh", ["release", "view", `v${version}`, "--json", "tagName"], { allowFailure: true }).ok) {
    const { notes } = plan({ redo: version });
    if (!createRelease(version, notes)) throw new Error(`the GitHub release for v${version} could not be written.`);
  }
  console.log(`release.js: this commit is v${version}, so it is built and published again.`);
  report({ published: "true", ...describeVersion(version) });
}

if (import.meta.main) {
  try {
    main(process.argv.slice(2));
  } catch (error) {
    console.error(`::error::release.js: ${error.message}`);
    process.exit(1);
  }
}
