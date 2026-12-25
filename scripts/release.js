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
// nothing to undo. A run repeated on a commit whose release was tagged but never got its files
// finishes that release, unless a newer version is out: that one has everything in it already.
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
// squash merge writes it; what follows, up to the next empty line, is the note. In small letters
// it needs its colon: a sentence about a breaking change can happen to wrap right there.
const BREAKING_FOOTERS = [
  /^[\s|*]*BREAKING[ -]CHANGE(?:[:\s]+|$)((?:.*\S.*(?:\n|$))*)/m,
  /^[\s|*]*BREAKING[ -]CHANGE:[:\s]*((?:.*\S.*(?:\n|$))*)/im,
];
// What git and GitHub's Revert button write, "Reapply" being git's revert of a revert. After a merge
// commit's hash comes a comma. A bare "revert: x" names no commit and is not one.
const REVERT = /^(Reapply|Revert|revert:)\s"?([\s\S]+?)"?\s*This reverts commit (\w{7,40})[.,]/i;
// In a squashed pull request, a line of its own for each commit.
const SQUASHED = /^\* (\w+)(?:\([^)]*\))?!?: /gm;
// With one of these in the newest commit of a push, GitHub starts no workflow for it.
const SKIPS_CI = /\[(skip ci|ci skip|no ci|skip actions|actions skip)\]/i;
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
  const footer = BREAKING_FOOTERS.map((form) => form.exec(body)).find(Boolean);
  if (!revert && !header && !footer) return null;

  let type = "", scope = "", text = subject, reverts = "";
  if (revert) {
    const title = revert[2].trim().split("\n")[0];
    [type, text, reverts] = ["revert", /^reapply$/i.test(revert[1]) ? `reapply ${title}` : title, revert[3]];
  } else if (header) {
    [type, scope, text] = [header[1].toLowerCase(), header[2] || "", header[4]];
  }
  // A breaking change counts whether or not its note says anything.
  const isBreaking = Boolean(footer || (header && header[3]));
  const breaking = isBreaking ? (footer && footer[1].trim().replace(/\s*\n\s*/g, " ")) || text : "";
  const level = isBreaking ? "major" : revert ? "patch" : Object.hasOwn(BUMPS, type) ? BUMPS[type] : null;
  // A squashed revert can hold a fix or a breaking change as well, or take back a second change.
  const isReleasing = ([, name]) => Object.hasOwn(BUMPS, name.toLowerCase());
  const doesMore = Boolean(revert) &&
    (isBreaking || `${subject}\n${body}`.match(/This reverts commit \w{7,40}/gi).length > 1 || [...body.matchAll(SQUASHED)].some(isReleasing));
  return { hash, type, scope, text, breaking, level, reverts, doesMore };
}

/**
 * Without any change that ends up where the last release left it, and without the reverts in between.
 * Newest first. However often a change was taken back and put back, only its first and last commit count:
 * if both leave it in, or both leave it out, the first one says what happened; if not, nothing did.
 * `earlier` holds the reverts already released, which tell what a newer one is about.
 * A revert that does more than that always stays.
 */
export function withoutUndone(commits, earlier = []) {
  const known = [...commits, ...earlier];
  const chains = new Map();
  for (const commit of commits) {
    // Back through the reverts to the change they are all about. Each one turns in into out, or back.
    let [change, isIn, at] = [commit.hash, true, commit];
    while (at?.reverts) {
      const { reverts } = at;
      at = known.slice(known.indexOf(at) + 1).find((c) => c.hash.startsWith(reverts));
      [change, isIn] = [at?.hash ?? reverts, !isIn];
    }
    chains.set(change, [...(chains.get(change) ?? []), { commit, isIn }]);
  }
  const kept = new Set(commits.filter((c) => c.doesMore));
  for (const chain of chains.values()) {
    if (chain[0].isIn === chain.at(-1).isIn) kept.add(chain.at(-1).commit);
  }
  return commits.filter((c) => kept.has(c));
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
  const done = spawnSync(command, args, { input, encoding: "utf8", maxBuffer: Infinity, stdio: ["pipe", "pipe", "inherit"] });
  if (done.error) throw done.error;
  if (done.status !== 0 && !allowFailure) {
    throw new Error(`${command} ${args.join(" ")} failed (exit ${done.status})`);
  }
  return { ok: done.status === 0, out: done.stdout.trim() };
}

const git = (...args) => run("git", args).out;

/** What the commits that `git log` lists for these arguments mean for a release, newest first.
 * By default git goes by date, which can put a commit before its own revert. --topo-order never does. */
function readCommits(...args) {
  const out = git("log", "--topo-order", "--format=%H%x1f%B%x1e", ...args);
  return out
    .split("\x1e")
    .map((record) => record.replace(/^\n/, ""))
    .filter(Boolean)
    .map((record) => {
      const [hash, message] = record.split("\x1f");
      const [subject, ...body] = message.trimStart().split(/\r?\n/);
      return parseCommit({ hash, subject, body: body.join("\n").trim() });
    })
    .filter(Boolean);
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
  const released = previous ? readCommits("-i", "--grep=This reverts commit", `v${previous}`) : [];
  const commits = withoutUndone(readCommits(previous ? `v${previous}..HEAD` : "HEAD"), released);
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

/** Writes the GitHub release for a tag that is already pushed. */
function publishNotes(version, notes) {
  if (createRelease(version, notes)) return;
  // The next job uploads to the draft, so without it the run must stop. Running it again
  // finds the tag and writes the draft (unfinished, below).
  if (SETTINGS.draft) throw new Error(`v${version} is tagged, but its GitHub release could not be written. Re-run this job.`);
  console.log(`::warning::v${version} is tagged, but its GitHub release could not be written here.`);
}

/** Whether HEAD is the newest commit of the branch. If not, the run for the newest commit releases it. */
function isTip(branch) {
  const tip = git("ls-remote", "origin", `refs/heads/${branch}`).split(/\s/)[0];
  if (tip === git("rev-parse", "HEAD")) return true;
  git("fetch", "--quiet", "--tags", "origin", `refs/heads/${branch}`);
  const released = git("tag", "--contains", "HEAD", "--list", "v*").split("\n")[0];
  if (released) {
    console.log(`::notice::this commit is already released, in ${released}.`);
  } else if (SKIPS_CI.test(git("log", "-1", "--format=%B", tip))) {
    throw new Error(`${branch} has moved on to ${tip.slice(0, 7)}, which asked for no workflow run, so nothing would release this. Run the release workflow on ${branch} by hand.`);
  } else {
    console.log(`::notice::${branch} has moved on to ${tip.slice(0, 7)}; the run for that commit releases this too.`);
  }
  return false;
}

/** Whether `version` is the release made from HEAD: its tag is here or, in mode "commit", on the commit made from here. */
function isReleaseOfHead(version) {
  if (!version || !git("tag", "--list", `v${version}`)) return false;
  const places = git("rev-list", "--parents", "-1", `v${version}`).split(" ").slice(0, SETTINGS.mode === "commit" ? 2 : 1);
  return places.includes(git("rev-parse", "HEAD"));
}

/** Whether a version tagged from this very commit still needs its GitHub release or its files, and how much of it is there. */
function unfinished(version) {
  const newest = latestVersion(git("tag", "--list", "v*").split("\n")).join(".");
  if (newest !== version) {
    console.log(`::notice::this commit is v${version}, and v${newest} is out already, with all of it in it.`);
    return null;
  }
  // From the list, so that GitHub not answering stops the run instead of passing for "no release".
  const releases = JSON.parse(run("gh", ["release", "list", "--limit", "100", "--json", "tagName"]).out);
  if (!releases.some((release) => release.tagName === `v${version}`)) return { written: false };
  const { isDraft, assets } = JSON.parse(run("gh", ["release", "view", `v${version}`, "--json", "isDraft,assets"]).out);
  if (isDraft || !assets.length) return { written: true };
  console.log(`::notice::this commit is v${version}, which is published. If a later job failed, use "Re-run failed jobs".`);
  return null;
}

function main(argv) {
  const { dryRun, plan: planOnly, expect } = readArguments(argv);
  const { branch } = SETTINGS;
  // A release pushes to the branch. Nothing but the release workflow, running for it, may do that.
  if (!dryRun && !(process.env.GITHUB_ACTIONS === "true" && process.env.GITHUB_REF === `refs/heads/${branch}`)) {
    throw new Error(`only the release workflow on ${branch} makes a release. To see what it would do: --dry-run`);
  }
  const { previous, version, bump, notes } = plan();
  const tellsWorkflow = planOnly || !dryRun;
  const check = (made) => {
    if (expect && expect !== made) throw new Error(`expected v${expect}, but the commits now make v${made}.`);
  };

  // A run started again after the tag was pushed: finish that release instead of doing nothing.
  const tagged = version ?? previous;
  if (tellsWorkflow && isReleaseOfHead(tagged)) {
    check(tagged);
    const state = unfinished(tagged);
    if (!state) return;
    const outputs = describeVersion(tagged);
    if (!planOnly && !state.written) publishNotes(tagged, notes ?? plan({ redo: tagged }).notes ?? `v${tagged}, tagged by hand.\n`);
    console.log(`release.js: this commit is v${tagged}, which was never finished, so it is built and published again.`);
    report({ [planOnly ? "release" : "published"]: "true", ...outputs });
    return;
  }

  const since = previous ? `since v${previous}` : "yet";
  if (!version) {
    console.log(`release.js: nothing that changes the app ${since}, so there is nothing to release.`);
    return;
  }
  // The runner would take "##[...]" from a commit message as a command to itself.
  const shown = notes.replaceAll("##[", "## [");
  console.log(`release.js: ${bump} release, ${previous ? `v${previous} -> ` : ""}v${version}\n\n${shown}`);

  // Before anything is written: a version that cannot be built is never tagged.
  const outputs = describeVersion(version);
  if (tellsWorkflow && !isTip(branch)) return;
  check(version);
  if (git("tag", "--list", `v${version}`)) throw new Error(`v${version} is already tagged, on another commit.`);
  if (planOnly) report({ release: "true", ...outputs });
  if (dryRun) {
    console.log("release.js: dry run, nothing was changed.");
    return;
  }

  if (SETTINGS.mode === "commit") commitVersion(version, notes);
  git("tag", `v${version}`);
  // Together or not at all. In mode "tag" the branch is already there, and naming it makes the
  // push fail, tag and all, if someone else pushed in the meantime.
  git("push", "--atomic", "origin", `HEAD:refs/heads/${branch}`, `refs/tags/v${version}`);
  publishNotes(version, notes);
  report({ published: "true", ...outputs });
}

if (import.meta.main) {
  try {
    main(process.argv.slice(2));
  } catch (error) {
    console.error(`::error::release.js: ${error.message}`);
    process.exit(1);
  }
}
