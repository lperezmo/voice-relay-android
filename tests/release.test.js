// Tests for scripts/release.js, the same in every repository that uses it: both modes are tested
// against throwaway repositories, whatever SETTINGS says here. Run with: bun test tests
import { afterEach, beforeEach, describe, expect, setDefaultTimeout, test } from "bun:test";
import { spawnSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { SETTINGS, TITLE, bumpFor, latestVersion, nextVersion, parseCommit, renderNotes, updateChangelog, withoutUndone } from "../scripts/release.js";

const ROOT = path.resolve(import.meta.dir, "..");
// Some tests make a dozen releases one after another.
setDefaultTimeout(60_000);
const URL = "https://github.com/lperezmo/just-scan";
const parsed = (...subjects) => subjects.map((subject, i) => parseCommit({ hash: `${i}`.repeat(40), subject }));

describe("what a commit means", () => {
  const level = (subject, body) => parseCommit({ hash: "a", subject, body })?.level ?? null;

  test("only fix, feat, perf and what SETTINGS adds release anything", () => {
    expect(level("fix: a")).toBe("patch");
    expect(level("perf(core): a")).toBe("patch");
    expect(level("feat(ui): a")).toBe("minor");
    expect(level("FEAT: a")).toBe("minor");
    for (const type of SETTINGS.alsoPatch) expect(level(`${type}: a`)).toBe("patch");
    for (const quiet of ["docs: a", "ci: a", "chore(deps): a", "Merge branch 'x'", "fix a thing", "constructor: a", "toString: a"]) {
      expect(level(quiet)).toBeNull();
    }
  });

  test("a breaking change is major, however it is marked", () => {
    expect(parseCommit({ hash: "a", subject: "feat!: drop old lists" }).breaking).toBe("drop old lists");
    expect(level("chore(api)!: x")).toBe("major");
    const footer = parseCommit({ hash: "a", subject: "fix: x", body: "why\n\nBREAKING CHANGE: saved lists\nare gone\n\nmore" });
    expect([footer.level, footer.breaking]).toEqual(["major", "saved lists are gone"]);
    const below = parseCommit({ hash: "a", subject: "feat: x", body: "BREAKING CHANGE:\nthe note is on the next line" });
    expect([below.level, below.breaking]).toEqual(["major", "the note is on the next line"]);
    // As a squash merge lists it, in other spellings, and with nothing after it.
    for (const body of ["* feat: y\n\n* BREAKING CHANGE: z", "  BREAKING-CHANGE: z", "breaking change: z", "BREAKING CHANGE z"]) {
      expect(level("feat: x", body)).toBe("major");
    }
    const empty = parseCommit({ hash: "a", subject: "feat!: x", body: "BREAKING CHANGE: " });
    expect([empty.level, empty.breaking]).toEqual(["major", "x"]);
    // But a sentence that happens to wrap there says nothing.
    expect(level("fix: x", "Old lists still open, so this is not a\nbreaking change for anyone who upgrades.")).toBe("patch");
    // Also under a title that says nothing itself, such as a merge commit.
    expect(level("Merge pull request #3", "BREAKING CHANGE: z")).toBe("major");
    expect(level("fix: x", "this is not a BREAKING CHANGE: really")).toBe("patch");
  });

  test("a revert is a patch when it names the commit it takes back", () => {
    const button = parseCommit({ hash: "b", subject: 'Revert "feat: a (#6)"', body: "This reverts commit 0123456789abcdef0123456789abcdef01234567." });
    expect([button.level, button.type, button.text, button.reverts.length]).toEqual(["patch", "revert", "feat: a (#6)", 40]);
    expect(level('Revert "feat: a (#6)" (#8)', "This reverts commit 0123456.")).toBe("patch");
    const merged = "This reverts commit 0123456789abcdef0123456789abcdef01234567, reversing\nchanges made to 89abcdef0123456789abcdef0123456789abcdef.";
    expect(level('Revert "Merge pull request #7 from a/b"', merged)).toBe("patch");
    const again = parseCommit({ hash: "b", subject: 'Reapply "feat: a"', body: "This reverts commit 0123456." });
    expect([again.level, again.type, again.text, again.reverts]).toEqual(["patch", "revert", "reapply feat: a", "0123456"]);
    expect(level('Revert "feat: a"', "Reverts lperezmo/just-scan#6")).toBeNull();
    expect(level("revert: a")).toBeNull();
  });

  test("a change taken back before it was ever released leaves nothing", () => {
    const feat = parseCommit({ hash: "0123456789abcdef0123456789abcdef01234567", subject: "feat: a" });
    const undo = parseCommit({ hash: "b".repeat(40), subject: 'Revert "feat: a"', body: `This reverts commit ${feat.hash}.` });
    const fix = parseCommit({ hash: "c".repeat(40), subject: "fix: c" });
    expect(withoutUndone([undo, fix, feat])).toEqual([fix]);
    // The commit it names shipped in an earlier version: the revert stands.
    expect(bumpFor(withoutUndone([undo]))).toBe("patch");
    // Taken back, and that taken back too: the change is in. Once more, and it is out again.
    const redo = parseCommit({ hash: "d".repeat(40), subject: 'Reapply "feat: a"', body: `This reverts commit ${undo.hash}.` });
    const out = parseCommit({ hash: "e".repeat(40), subject: 'Revert "Reapply "feat: a""', body: `This reverts commit ${redo.hash}.` });
    expect(withoutUndone([redo, undo, feat])).toEqual([feat]);
    expect(withoutUndone([out, redo, undo, feat])).toEqual([]);
  });

  test("a revert of a revert puts the change back, however git words it", () => {
    const [a, b, c] = ["a", "b", "c"].map((letter) => letter.repeat(40));
    for (const subject of ['Revert "Revert "feat: a""', 'Reapply "feat: a"']) {
      const kept = withoutUndone([
        parseCommit({ hash: c, subject, body: `This reverts commit ${b}.` }),
        parseCommit({ hash: b, subject: 'Revert "feat: a"', body: `This reverts commit ${a}.` }),
        parseCommit({ hash: a, subject: "feat: a" }),
      ]);
      expect(kept.map((commit) => commit.text)).toEqual(["a"]);
      expect(bumpFor(kept)).toBe("minor");
    }
  });

  test("every way to take a change back and put it back, released at any point, counts for what changed", () => {
    const hash = (i) => String.fromCharCode(97 + i).repeat(40);
    const wrong = [];
    let histories = 0;
    // targets[i] is the commit that commit i takes back; states[i] is whether the feature is in after it.
    const check = (targets, states) => {
      const commits = targets.map((target, i) =>
        parseCommit(target === null
          ? { hash: hash(i), subject: "feat: a" }
          : { hash: hash(i), subject: 'Revert "a"', body: `This reverts commit ${hash(target)}.` }),
      );
      for (let released = 0; released < commits.length; released++) {
        histories++;
        const isIn = states.at(-1);
        const wasIn = released > 0 && states[released - 1];
        const want = isIn === wasIn ? null : released ? "patch" : "minor";
        const earlier = commits.slice(0, released).filter((c) => c.reverts).reverse();
        const got = bumpFor(withoutUndone(commits.slice(released).reverse(), earlier));
        if (got !== want) wrong.push({ targets, released, want, got });
      }
      if (commits.length > 5) return;
      // Only a commit whose effect is there now can be taken back.
      states.forEach((state, i) => {
        if (state === states.at(-1)) check([...targets, i], [...states, !state]);
      });
    };
    check([null], [true]);
    expect(wrong).toEqual([]);
    expect(histories).toBe(106);
  });

  test("taking back one change says nothing about another", () => {
    const [a, b, c, d] = ["a", "b", "c", "d"].map((letter) => letter.repeat(40));
    const feat = parseCommit({ hash: a, subject: "feat: a" });
    const fix = parseCommit({ hash: b, subject: "fix: b" });
    const undoFeat = parseCommit({ hash: c, subject: 'Revert "feat: a"', body: `This reverts commit ${a}.` });
    const undoOld = parseCommit({ hash: d, subject: 'Revert "fix: old"', body: "This reverts commit 1234567." });
    expect(withoutUndone([undoOld, undoFeat, fix, feat])).toEqual([undoOld, fix]);
    // Two changes from earlier versions, taken back: both reverts stand.
    const undoOlder = parseCommit({ hash: "e".repeat(40), subject: 'Revert "fix: older"', body: "This reverts commit 7654321." });
    expect(withoutUndone([undoOlder, undoOld])).toEqual([undoOlder, undoOld]);
    // A hash may be written short.
    const short = parseCommit({ hash: "f".repeat(40), subject: 'Revert "feat: a"', body: `This reverts commit ${a.slice(0, 7)}.` });
    expect(withoutUndone([short, feat])).toEqual([]);
  });

  test("a squashed revert that also fixes something, or takes back a second change, is still released", () => {
    const [a, b] = ["a", "b"].map((letter) => letter.repeat(40));
    const feat = parseCommit({ hash: a, subject: "feat: a (#1)" });
    const squash = (rest) =>
      parseCommit({ hash: b, subject: 'Revert "feat: a (#1)" (#2)', body: `* Revert "feat: a (#1)"\n\nThis reverts commit ${a}.\n\n${rest}` });
    for (const rest of ["* fix: crash on start", "* fix(ui): crash", '* Revert "fix: old"\n\nThis reverts commit 1234567.']) {
      expect(bumpFor(withoutUndone([squash(rest), feat]))).toBe("patch");
    }
    expect(withoutUndone([squash("* docs: say so"), feat])).toEqual([]);
    expect(bumpFor(withoutUndone([squash("* refactor!: drop old lists\n\nBREAKING CHANGE: lists are gone"), feat]))).toBe("major");
    // All of it in the title is unusual, and no trouble.
    expect(parseCommit({ hash: b, subject: `Revert "feat: a" This reverts commit ${a}.` }).reverts).toBe(a);
  });

  test("a commit can opt out", () => {
    expect(parseCommit({ hash: "a", subject: "feat: x [skip release]" })).toBeNull();
    expect(parseCommit({ hash: "a", subject: "feat: x", body: "[release skip]" })).toBeNull();
  });
});

describe("the next version", () => {
  test("the highest bump wins", () => {
    expect(bumpFor(parsed("docs: a").filter(Boolean))).toBeNull();
    expect(bumpFor(parsed("fix: a", "fix: b"))).toBe("patch");
    expect(bumpFor(parsed("fix: a", "feat: b", "fix: c"))).toBe("minor");
    expect(bumpFor(parsed("feat: a", "fix!: b"))).toBe("major");
  });

  test("counts up from the highest tag, by number and not by text", () => {
    const last = latestVersion(["v1.9.0", "v1.10.0", "v1.2.3", "v1.10.0-beta", "vnext", "1.11.0", ""]);
    expect(last).toEqual([1, 10, 0]);
    expect(nextVersion(last, "patch")).toBe("1.10.1");
    expect(nextVersion(last, "minor")).toBe("1.11.0");
    expect(nextVersion(last, "major")).toBe("2.0.0");
  });

  test("the first release is 1.0.0", () => {
    expect(latestVersion([""])).toBeNull();
    expect(nextVersion(null, "patch")).toBe("1.0.0");
  });
});

describe("the notes", () => {
  test("come out as semantic-release wrote them", () => {
    // Version 1.1.1, as semantic-release wrote it.
    const hash = "9eeac06aedd7941dda280e7ece9a8623a71b433b";
    const commits = [parseCommit({ hash, subject: "fix: forget a saved list once it is cleared (#7)" })];
    const notes = renderNotes({ version: "1.1.1", previous: "1.1.0", bump: "patch", commits, repoUrl: URL, date: "2026-12-22" });
    expect(notes).toBe(
      `## [1.1.1](${URL}/compare/v1.1.0...v1.1.1) (2026-12-22)\n\n\n### Bug Fixes\n\n` +
        `* forget a saved list once it is cleared ([#7](${URL}/issues/7)) ([9eeac06](${URL}/commit/${hash}))\n`,
    );
  });

  test("sections and lines are sorted, and breaking changes come last", () => {
    const commits = parsed("feat: zebra", "fix(ui): b", "feat!: apple", "docs: hidden", "fix: a").filter(Boolean);
    commits.push(parseCommit({ hash: "9".repeat(40), subject: 'Revert "feat: old"', body: "This reverts commit 1234567." }));
    const notes = renderNotes({ version: "2.0.0", previous: "1.1.1", bump: "major", commits, repoUrl: URL, date: "2027-01-01" });
    const lines = notes.split("\n").filter((line) => /^(#|\*)/.test(line)).map((line) => line.replace(/ \(\[.*/, ""));
    expect(lines).toEqual([
      `# [2.0.0](${URL}/compare/v1.1.1...v2.0.0) (2027-01-01)`,
      "### Bug Fixes", "* a", "* **ui:** b",
      "### Features", "* apple", "* zebra",
      "### Reverts", "* feat: old",
      "### BREAKING CHANGES", "* apple",
    ]);
    expect(notes).not.toContain("hidden");
  });

  test("the first version has nothing to compare with", () => {
    const notes = renderNotes({ version: "1.0.0", previous: null, bump: "minor", commits: parsed("feat: a"), repoUrl: URL, date: "2026-12-22" });
    expect(notes.split("\n")[0]).toBe("# 1.0.0 (2026-12-22)");
  });

  test("go above every earlier version, under one title", () => {
    const old = "# Changelog\n\nWritten by semantic-release from the commits on `main`. Do not edit by hand.\n\n## [1.1.1](x) (d)\n\n\n### Bug Fixes\n\n* a\n";
    const once = updateChangelog(old, "# [1.2.0](y) (d)\n\n\n### Features\n\n* b\n");
    expect(once).toBe(`${TITLE}\n\n# [1.2.0](y) (d)\n\n\n### Features\n\n* b\n\n## [1.1.1](x) (d)\n\n\n### Bug Fixes\n\n* a\n`);
    expect(updateChangelog("", "# 1.0.0 (d)\n\n\n### Features\n\n* a\n")).toBe(`${TITLE}\n\n# 1.0.0 (d)\n\n\n### Features\n\n* a\n`);
  });
});

// The whole run, against a throwaway repository with a throwaway "GitHub" beside it.
describe("a release", () => {
  let dir, work, remote, outputs, ghLog;
  const sh = (cwd, command, args, env = {}) => {
    const clean = { GIT_CONFIG_GLOBAL: "/dev/null", GIT_CONFIG_NOSYSTEM: "1" };
    const done = spawnSync(command, args, { cwd, encoding: "utf8", env: { ...process.env, ...clean, ...env } });
    return { code: done.status, out: (done.stdout || "").trim(), err: done.stderr || "" };
  };
  const git = (...args) => {
    const done = sh(work, "git", ["-c", "user.name=t", "-c", "user.email=t@example.com", ...args]);
    if (done.code !== 0) throw new Error(`git ${args.join(" ")}: ${done.err}`);
    return done.out;
  };
  const commit = (subject) => {
    fs.appendFileSync(path.join(work, "file.txt"), `${subject}\n`);
    git("add", "-A");
    git("commit", "-q", "-m", subject);
  };
  const push = () => git("push", "-q", "origin", "HEAD:refs/heads/main");
  /** Commit and push, as a merge would. */
  const merge = (subject) => { commit(subject); push(); };
  // `gh` makes writing to the stand-in for GitHub fail, `down` everything. `there` is what it has for
  // the version `of`: null for no release, or whether that is a draft and which files it has.
  const release = (args = [], { gh = 0, down = 0, there = null, of = "v1.0.0", env = {} } = {}) => {
    fs.writeFileSync(outputs, "");
    fs.writeFileSync(ghLog, "");
    return sh(work, process.execPath, ["scripts/release.js", ...args], {
      GITHUB_ACTIONS: "true",
      GITHUB_REF: "refs/heads/main",
      ...env,
      GITHUB_REPOSITORY: "lperezmo/just-scan",
      GITHUB_SERVER_URL: "https://github.com",
      GITHUB_OUTPUT: outputs,
      GH_LOG: ghLog,
      GH_CREATE_EXIT: String(gh),
      GH_DOWN: String(down),
      GH_LIST: JSON.stringify(there ? [{ tagName: of }] : []),
      GH_VIEW: JSON.stringify(there),
      PATH: `${path.join(dir, "bin")}:${process.env.PATH}`,
    });
  };
  const onRemote = (...args) => sh(remote, "git", args).out;
  const reported = () => fs.readFileSync(outputs, "utf8");
  const ghCalls = () => fs.readFileSync(ghLog, "utf8");

  const DRAFT = { isDraft: true, assets: [] };
  const BARE = { isDraft: false, assets: [] };
  const PUBLISHED = { isDraft: false, assets: [{ name: "app.apk" }] };

  /** A repository whose script has these settings, with one feature on main and nothing released. */
  const start = (settings) => {
    dir = fs.mkdtempSync(path.join(os.tmpdir(), "release-test-"));
    [work, remote, outputs, ghLog] = ["work", "remote.git", "outputs", "gh.log"].map((name) => path.join(dir, name));
    fs.mkdirSync(path.join(dir, "bin"));
    fs.writeFileSync(
      path.join(dir, "bin/gh"),
      '#!/bin/sh\n[ "$GH_DOWN" = 0 ] || exit 1\nif [ "$2" = list ]; then echo "$GH_LIST"; exit; fi\nif [ "$2" = view ]; then echo "$GH_VIEW"; exit; fi\n{ echo "$@"; cat; } >> "$GH_LOG"\nexit "$GH_CREATE_EXIT"\n',
      { mode: 0o755 },
    );
    sh(dir, "git", ["init", "-q", "--bare", "-b", "main", remote]);
    sh(dir, "git", ["init", "-q", "-b", "main", work]);
    const add = (name, text) => {
      fs.mkdirSync(path.dirname(path.join(work, name)), { recursive: true });
      fs.writeFileSync(path.join(work, name), text, { mode: 0o755 });
    };
    const all = { branch: "main", mode: "tag", files: [], draft: false, alsoPatch: [], versionCode: false, ...settings };
    const source = fs.readFileSync(path.join(ROOT, "scripts/release.js"), "utf8");
    const changed = source.replace(/export const SETTINGS = \{[\s\S]*?\n\};/, () => `export const SETTINGS = ${JSON.stringify(all)};`);
    expect(changed).not.toBe(source);
    add("scripts/release.js", changed);
    // Stand-ins: 1.2.3 has the code 1020300, and nothing above 99 has one.
    add("scripts/version_code.sh", '#!/bin/sh\necho "$1" | awk -F. \'$2 > 99 || $3 > 99 { exit 1 } { print $1 * 1000000 + $2 * 10000 + $3 * 100 }\'\n');
    add("scripts/set_version.sh", '#!/bin/sh\necho "version $1" > version.txt\n');
    add("version.txt", "version 0.0.0\n");
    add("CHANGELOG.md", "");
    git("remote", "add", "origin", remote);
    merge("feat: scan any code");
  };
  afterEach(() => fs.rmSync(dir, { recursive: true, force: true }));

  describe("that writes the version into files", () => {
    beforeEach(() => start({ mode: "commit", files: ["version.txt"], versionCode: true }));

    test("tags, writes, pushes and reports, then counts up from there", () => {
      const first = release();
      expect(first.code).toBe(0);
      expect(onRemote("tag", "--list")).toBe("v1.0.0");
      expect(onRemote("rev-parse", "v1.0.0")).toBe(onRemote("rev-parse", "main"));
      expect(onRemote("log", "-1", "--format=%s|%an", "main")).toBe("chore(release): 1.0.0 [skip ci]|github-actions[bot]");
      expect(onRemote("log", "-1", "--format=%b", "main")).toContain("### Features");
      expect(onRemote("show", "main:version.txt")).toBe("version 1.0.0");
      expect(onRemote("show", "main:CHANGELOG.md")).toStartWith(`${TITLE.replace(`\`${SETTINGS.branch}\``, "`main`")}\n\n# 1.0.0 (`);
      expect(onRemote("show", "--stat", "--format=", "main")).not.toContain("file.txt");
      expect(reported()).toBe("published=true\nversion=1.0.0\ntag=v1.0.0\nversion_code=1000000\n");
      expect(ghCalls()).toStartWith("release create v1.0.0 --verify-tag --title v1.0.0 --notes-file -\n# 1.0.0 (");
      expect(ghCalls()).toContain("* scan any code ([");

      // Nothing new, not even when the run is for the release commit itself: nothing happens.
      expect([release([], { there: PUBLISHED }).code, reported()]).toEqual([0, ""]);
      merge("docs: say more");
      const quiet = release();
      expect([quiet.code, reported()]).toEqual([0, ""]);
      expect(quiet.out).toContain("nothing to release");
      expect(onRemote("tag", "--list")).toBe("v1.0.0");

      // The release commit itself is never counted again.
      merge("fix(ui): a small thing (#12)");
      expect(release().code).toBe(0);
      expect(onRemote("tag", "--list")).toBe("v1.0.0\nv1.0.1");
      const log = onRemote("show", "main:CHANGELOG.md");
      expect(log).toContain("## [1.0.1](https://github.com/lperezmo/just-scan/compare/v1.0.0...v1.0.1) (");
      expect(log).toContain("* **ui:** a small thing ([#12](https://github.com/lperezmo/just-scan/issues/12)) ([");
      expect(log.indexOf("[1.0.1]")).toBeLessThan(log.indexOf("# 1.0.0 ("));
      expect(log.match(/^# Changelog$/gm).length).toBe(1);
      expect(log).not.toContain("say more");
    });

    test("a version with no valid code is never tagged", () => {
      git("tag", "v1.99.0", "HEAD");
      merge("feat: one too many");
      const stuck = release();
      expect(stuck.code).not.toBe(0);
      expect(git("tag", "--list")).toBe("v1.99.0");
      expect(git("status", "--porcelain")).toBe("");
      expect(onRemote("tag", "--list")).toBe("");
    });

    test("a GitHub release that cannot be written does not undo the release", () => {
      const done = release([], { gh: 1 });
      expect(done.code).toBe(0);
      expect(done.out).toContain("::warning::v1.0.0 is tagged");
      expect(onRemote("tag", "--list")).toBe("v1.0.0");
      expect(reported()).toContain("version=1.0.0\n");
    });

    test("a run repeated on the same commit finishes a release that has no files yet", () => {
      const before = git("rev-parse", "HEAD");
      expect(release().code).toBe(0);
      const tip = onRemote("rev-parse", "main");
      const all = "version=1.0.0\ntag=v1.0.0\nversion_code=1000000\n";
      // GitHub checks the first commit out again; some workflows check out the branch.
      for (const place of [before, tip]) {
        git("checkout", "-q", place);
        expect([release([], { there: BARE }).code, reported(), ghCalls()]).toEqual([0, `published=true\n${all}`, ""]);
        expect([release(["--plan"], { there: BARE }).code, reported(), ghCalls()]).toEqual([0, `release=true\n${all}`, ""]);
        expect([release(["--plan"]).code, reported(), ghCalls()]).toEqual([0, `release=true\n${all}`, ""]);
        expect([release(["--expect", "1.0.0"]).code, reported()]).toEqual([0, `published=true\n${all}`]);
        expect(ghCalls()).toStartWith("release create v1.0.0 --verify-tag --title v1.0.0 --notes-file -\n# 1.0.0 (");
        expect(ghCalls()).toContain("* scan any code ([");
        expect(release(["--expect", "1.0.1"], { there: BARE }).code).not.toBe(0);
        expect([release([], { there: PUBLISHED }).code, reported(), ghCalls()]).toEqual([0, "", ""]);
      }
      expect([onRemote("rev-parse", "main"), onRemote("tag", "--list")]).toEqual([tip, "v1.0.0"]);
    });
  });

  describe("that only tags, and leaves a draft for the build", () => {
    beforeEach(() => start({ mode: "tag", draft: true }));

    test("tags the commit it runs on and changes nothing else", () => {
      const before = git("rev-parse", "HEAD");
      expect(release().code).toBe(0);
      expect(onRemote("rev-parse", "v1.0.0")).toBe(before);
      expect(onRemote("rev-parse", "main")).toBe(before);
      expect(git("status", "--porcelain")).toBe("");
      expect(reported()).toBe("published=true\nversion=1.0.0\ntag=v1.0.0\n");
      expect(ghCalls()).toStartWith("release create v1.0.0 --verify-tag --title v1.0.0 --notes-file - --draft\n# 1.0.0 (");

      merge("ci: quiet");
      expect([release().code, reported(), ghCalls()]).toEqual([0, "", ""]);
      merge("feat: more");
      expect(release().code).toBe(0);
      expect(onRemote("tag", "--list")).toBe("v1.0.0\nv1.1.0");
    });

    test("stops when the draft cannot be written, and the next run finishes the job", () => {
      const failed = release([], { gh: 1 });
      expect(failed.code).not.toBe(0);
      expect(failed.err).toContain("Re-run this job");
      expect(reported()).toBe("");
      expect(onRemote("tag", "--list")).toBe("v1.0.0");

      expect(release().code).toBe(0);
      expect(reported()).toContain("tag=v1.0.0\n");
      expect(ghCalls()).toContain("release create v1.0.0 --verify-tag");
      expect(ghCalls()).toContain("* scan any code ([");
      expect(onRemote("tag", "--list")).toBe("v1.0.0");
    });

    test("a run repeated after the draft was made builds it again without a second release", () => {
      expect(release().code).toBe(0);
      expect(release([], { there: DRAFT }).code).toBe(0);
      expect(reported()).toBe("published=true\nversion=1.0.0\ntag=v1.0.0\n");
      expect(ghCalls()).toBe("");
      expect(release(["--plan"], { there: DRAFT }).code).toBe(0);
      expect(reported()).toBe("release=true\nversion=1.0.0\ntag=v1.0.0\n");
      // A dry run on that commit reports nothing.
      expect([release(["--dry-run"], { there: DRAFT }).code, reported()]).toEqual([0, ""]);
    });

    test("a run repeated after everything was published leaves the published files alone", () => {
      expect(release().code).toBe(0);
      const again = release([], { there: PUBLISHED });
      expect([again.code, reported(), ghCalls()]).toEqual([0, "", ""]);
      expect(again.out).toContain("which is published");
    });

    test("an old run repeated after a newer version leaves the old one alone", () => {
      const old = git("rev-parse", "HEAD");
      expect(release().code).toBe(0);
      merge("feat: more");
      expect(release().code).toBe(0);
      git("checkout", "-q", old);
      const late = release([], { there: DRAFT });
      expect([late.code, reported(), ghCalls()]).toEqual([0, "", ""]);
      expect(late.out).toContain("v1.1.0 is out already");
    });

    test("the commit before a tagged one is not taken for the release", () => {
      const old = git("rev-parse", "HEAD");
      merge("fix: a");
      expect(release().code).toBe(0);
      git("checkout", "-q", old);
      const late = release([], { there: DRAFT });
      expect([late.code, reported()]).toEqual([0, ""]);
      expect(late.out).toContain("already released, in v1.0.0");
    });

    test("GitHub not answering is not taken for a missing release", () => {
      expect(release().code).toBe(0);
      expect(release([], { down: 1 }).code).not.toBe(0);
      expect([reported(), ghCalls()]).toEqual(["", ""]);
    });

    test("a push that lands just before the tag stops the tag as well", () => {
      // The stand-in for git lets another commit in between the last look at main and the push.
      const real = sh(dir, "sh", ["-c", "command -v git"]).out;
      const other = git("commit-tree", "HEAD^{tree}", "-p", "HEAD", "-m", "feat: just before");
      fs.writeFileSync(
        path.join(dir, "bin/git"),
        `#!/bin/sh\nif [ "$1" = push ]; then "${real}" push -q origin ${other}:refs/heads/main; fi\nexec "${real}" "$@"\n`,
        { mode: 0o755 },
      );
      expect(release().code).not.toBe(0);
      expect([onRemote("rev-parse", "main"), onRemote("tag", "--list"), reported()]).toEqual([other, "", ""]);
    });
  });

  describe("in either mode", () => {
    beforeEach(() => start({ mode: "tag", alsoPatch: ["security"], versionCode: true }));

    test("only the release workflow on the branch releases", () => {
      const refused = [
        release([], { env: { GITHUB_ACTIONS: "" } }),
        release([], { env: { GITHUB_REF: "refs/heads/my-feature" } }),
        release(["--dryrun"]),
        release(["--dry-run", "now"]),
        release(["--expect"]),
        release(["--expect", "soon"]),
      ];
      for (const run of refused) expect(run.code).not.toBe(0);
      expect(refused[0].err).toContain("only the release workflow on main");
      expect(refused[2].err).toContain('cannot use argument "--dryrun"');
      expect(onRemote("tag", "--list")).toBe("");
      expect(git("tag", "--list")).toBe("");
      expect(git("status", "--porcelain")).toBe("");
      // A dry run is fine anywhere.
      expect(release(["--dry-run"], { env: { GITHUB_ACTIONS: "", GITHUB_REF: "" } }).code).toBe(0);
    });

    test("a dry run changes nothing, and a plan only tells the workflow", () => {
      const dry = release(["--dry-run"]);
      expect(dry.code).toBe(0);
      expect(dry.out).toContain("nothing was changed");
      expect(reported()).toBe("");
      expect(release(["--plan"]).code).toBe(0);
      expect(reported()).toBe("release=true\nversion=1.0.0\ntag=v1.0.0\nversion_code=1000000\n");
      expect([onRemote("tag", "--list"), git("tag", "--list"), git("status", "--porcelain"), ghCalls()]).toEqual(["", "", "", ""]);
    });

    test("releases only the version that was built", () => {
      const other = release(["--expect", "1.0.1"]);
      expect(other.code).not.toBe(0);
      expect(other.err).toContain("expected v1.0.1, but the commits now make v1.0.0");
      expect(onRemote("tag", "--list")).toBe("");
      expect(release(["--expect", "1.0.0"]).code).toBe(0);
      expect(onRemote("tag", "--list")).toBe("v1.0.0");
    });

    test("a revert of something already out is released; of something not yet out, it is not", () => {
      expect(release().code).toBe(0);
      commit("feat: a bad idea");
      git("revert", "--no-edit", "HEAD");
      merge("docs: nothing else");
      expect(release().out).toContain("nothing to release");
      merge("feat: shipped, then regretted");
      expect(release().code).toBe(0);
      git("revert", "--no-edit", "HEAD");
      push();
      expect(release().code).toBe(0);
      expect(onRemote("tag", "--list")).toBe("v1.0.0\nv1.1.0\nv1.1.1");
      expect(ghCalls()).toContain("### Reverts\n\n* feat: shipped, then regretted ([");
    });

    test("a feature that was taken back and put back before its release is in it", () => {
      git("revert", "--no-edit", "HEAD");
      git("revert", "--no-edit", "HEAD");
      push();
      expect(release().code).toBe(0);
      expect(onRemote("tag", "--list")).toBe("v1.0.0");
      expect(ghCalls()).toContain("### Features\n\n* scan any code ([");
      expect(ghCalls()).not.toContain("### Reverts");
    });

    test("a feature that is out, put back and taken back again since the last release, releases nothing", () => {
      merge("feat: shipped, then regretted");
      const feature = git("rev-parse", "HEAD");
      expect(release().code).toBe(0);
      git("revert", "--no-edit", feature);
      push();
      expect(release().code).toBe(0);
      expect(onRemote("tag", "--list")).toBe("v1.0.0\nv1.0.1");
      git("pull", "-q", "origin", "main");
      git("revert", "--no-edit", git("log", "-1", "--format=%H", "--grep", `This reverts commit ${feature}`));
      // The feature's own commit again, not the revert just made: only the released history tells they belong together.
      git("revert", "--no-edit", feature);
      push();
      expect(release().out).toContain("nothing to release");
      expect(onRemote("tag", "--list")).toBe("v1.0.0\nv1.0.1");
    });

    test("a merged branch whose dates are out of order does not lose a feature", () => {
      expect(release().code).toBe(0);
      const at = (seconds, ...args) => {
        const date = `${1893456000 + seconds} +0000`;
        const done = sh(work, "git", ["-c", "user.name=t", "-c", "user.email=t@example.com", ...args], { GIT_COMMITTER_DATE: date, GIT_AUTHOR_DATE: date });
        expect(done.code).toBe(0);
      };
      // The feature's clock ran ahead, so by date it comes after the commits that take it back and put it back.
      fs.appendFileSync(path.join(work, "file.txt"), "x\n");
      at(60, "commit", "-qam", "feat: x");
      git("checkout", "-q", "-b", "side");
      at(0, "revert", "--no-edit", "HEAD");
      at(1, "revert", "--no-edit", "HEAD");
      git("checkout", "-q", "main");
      fs.writeFileSync(path.join(work, "other.txt"), "c\n");
      git("add", "-A");
      at(61, "commit", "-qm", "docs: c");
      at(62, "merge", "-q", "--no-ff", "-m", "Merge side", "side");
      push();
      expect(release().code).toBe(0);
      expect(onRemote("tag", "--list")).toBe("v1.0.0\nv1.1.0");
      expect(ghCalls()).toContain("### Features\n\n* x ([");
    });

    test("a type the settings add makes a patch", () => {
      expect(release().code).toBe(0);
      merge("security: close a hole");
      expect(release().code).toBe(0);
      expect(onRemote("tag", "--list")).toBe("v1.0.0\nv1.0.1");
    });

    test("when main has moved on, it leaves the release to the newer run", () => {
      const old = git("rev-parse", "HEAD");
      merge("feat: meanwhile");
      const tip = onRemote("rev-parse", "main");
      git("checkout", "-q", old);
      const late = release();
      expect(late.code).toBe(0);
      expect(late.out).toContain("::notice::main has moved on");
      expect([onRemote("rev-parse", "main"), onRemote("tag", "--list"), reported(), ghCalls()]).toEqual([tip, "", "", ""]);
      // Nor is it worth building.
      expect([release(["--plan"]).code, reported()]).toEqual([0, ""]);
      // Once the newer run has released both, this one has nothing to say.
      git("checkout", "-q", "main");
      expect(release().code).toBe(0);
      git("tag", "-d", "v1.0.0");
      git("checkout", "-q", old);
      const later = release();
      expect([later.code, reported()]).toEqual([0, ""]);
      expect(later.out).toContain("already released, in v1.0.0");
    });

    test("when main has moved on to a commit that starts no run, it says that nobody will release this", () => {
      const old = git("rev-parse", "HEAD");
      merge("docs: a word [skip ci]");
      git("checkout", "-q", old);
      const late = release();
      expect(late.code).not.toBe(0);
      expect(late.err).toContain("Run the release workflow on main by hand");
      expect([onRemote("tag", "--list"), reported()]).toEqual(["", ""]);
    });

    test("a commit message cannot give the runner a command", () => {
      merge("feat!: a\n\nBREAKING CHANGE: ##[set-output name=published]true");
      const { code, out } = release(["--dry-run"]);
      expect(code).toBe(0);
      expect(out).toContain("set-output name=published");
      expect(out).not.toContain("##[");
    });

    test("a message with Windows line ends, or one that starts with an empty line, still counts", () => {
      expect(release().code).toBe(0);
      const add = (message) => git("reset", "-q", "--hard", git("commit-tree", "HEAD^{tree}", "-p", "HEAD", "-m", message));
      add("feat: x\r\n\r\nwhy");
      add("\nfix: y");
      push();
      expect(release().code).toBe(0);
      expect(onRemote("tag", "--list")).toBe("v1.0.0\nv1.1.0");
      expect(ghCalls()).toContain("* x ([");
      expect(ghCalls()).toContain("* y ([");
    });

    test("a version tagged by hand gets a release that says so", () => {
      expect(release().code).toBe(0);
      merge("docs: a word");
      git("tag", "v1.5.0");
      expect(release().code).toBe(0);
      expect(reported()).toContain("tag=v1.5.0\n");
      expect(ghCalls()).toContain("v1.5.0, tagged by hand.");
    });

    test("a breaking change right under the title counts", () => {
      expect(release().code).toBe(0);
      merge("fix: a\nBREAKING CHANGE: b");
      expect(release().code).toBe(0);
      expect(onRemote("tag", "--list")).toBe("v1.0.0\nv2.0.0");
    });

    test("a version tagged somewhere else is not tagged twice", () => {
      git("tag", "v1.0.0", git("commit-tree", "HEAD^{tree}", "-m", "elsewhere"));
      const twice = release();
      expect(twice.code).not.toBe(0);
      expect(twice.err).toContain("already tagged");
      expect(onRemote("tag", "--list")).toBe("");
    });
  });
});
