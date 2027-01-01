#!/usr/bin/env python3
"""quvi-review 스크립트의 점검 — `python3 .claude/skills/quvi-review/test_scripts.py`. GitHub 에도 모델에도 닿지 않는다.

리뷰는 저장소의 폴더 이름을 스크립트 안에 적어 두고 쓴다. 폴더가 바뀌면 리뷰는 실패하지 않고 조용히 덜 본다 — 그래서 저장소와
맞대는 점검을 CI(repo-checks)가 돌린다.
"""
import contextlib
import io
import os
import subprocess
import sys
import tempfile
import unittest
from datetime import datetime, timedelta
from pathlib import Path
from unittest import mock

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
os.environ["CODE_REVIEW_REPO"] = str(ROOT)
sys.path.insert(0, str(HERE))
import build       # noqa: E402
import missed      # noqa: E402
import moved       # noqa: E402
import nightly     # noqa: E402
import review      # noqa: E402
import ui_track    # noqa: E402


def files():
    return subprocess.run(["git", "-C", str(ROOT), "ls-files"], capture_output=True, text=True, check=True).stdout.splitlines()


class AreasFollowTheTree(unittest.TestCase):
    def test_every_module_has_an_area(self):
        self.assertEqual(review.area_gaps(files()), [], "a folder with code has no area of its own — add one to review.AREAS")

    def test_area_paths_exist(self):
        self.assertEqual(review.dead_paths(files()), [], "paths in review.AREAS that hold no file")

    def test_an_area_left_behind_by_a_rename_is_named(self):
        self.assertIn("apps/", review.dead_paths([f for f in files() if not f.startswith("apps/")]))

    def test_every_spec_is_named_by_an_area(self):
        named = {s for n in review.AREAS for s in review.area_specs(n)}
        self.assertEqual(sorted(set(review.spec_slugs()) - named), [], "specs no area names — add them to review.AREAS")

    def test_screen_paths_exist(self):
        fs = files()
        self.assertEqual([p for p in {moved.here(ROOT, p) for p in missed.UI_PATHS} if not any(f.startswith(p) for f in fs)], [])


class RenamedFolders(unittest.TestCase):
    OLD_JAVA = moved.was("quvi-agent/src/main/java/com/daquv/quviagent/A.java")
    NEW_JAVA = "quvi-agent/src/main/java/com/daquv/quviagent/A.java"

    def test_both_names_of_a_path(self):
        self.assertNotEqual(self.OLD_JAVA, self.NEW_JAVA)
        self.assertEqual(moved.now(self.OLD_JAVA), self.NEW_JAVA)
        for kept in (f"ghcr.io/daquv-core/{moved.OLD}-agent/x", f"{moved.OLD}-agent/0.1", f"http://{moved.OLD}-agent:8020/mcp"):
            self.assertEqual(moved.now(kept), kept)

    def test_a_fingerprint_survives_the_rename(self):
        for path in ((self.OLD_JAVA, self.NEW_JAVA), (moved.was("quvi-web/a.ts"), "quvi-web/a.ts")):
            self.assertEqual(*(review.fingerprint("Intent", p, "docs/spec/x.md X-I1", "t") for p in path))

    def test_only_real_changes_across_the_rename(self):
        with tempfile.TemporaryDirectory() as d:
            git = lambda *a: subprocess.run(["git", "-C", d, "-c", "user.name=t", "-c", "user.email=t@t", *a], check=True, capture_output=True, text=True).stdout.strip()
            def put(path, text):
                (Path(d) / path).parent.mkdir(parents=True, exist_ok=True)
                (Path(d) / path).write_text(text)
            git("init", "-q")
            body = moved.was("package com.daquv.quviagent;\n")
            put(self.OLD_JAVA, body)
            put(self.OLD_JAVA.replace("A.java", "B.java"), body + "int b = 1;\n")
            put("docs/x.md", f"Code: `{self.OLD_JAVA}`\n")
            git("add", "-A"); git("commit", "-qm", "old")
            since = git("rev-parse", "HEAD")
            git("rm", "-rq", ".")
            put(self.NEW_JAVA, moved.now(body))
            put(self.NEW_JAVA.replace("A.java", "B.java"), moved.now(body) + "int b = 2;\n")
            put("docs/x.md", f"Code: `{self.NEW_JAVA}`\n")
            git("add", "-A"); git("commit", "-qm", "new")
            self.assertEqual(moved.changed(d, since, git("rev-parse", "HEAD")), [self.NEW_JAVA.replace("A.java", "B.java")])


class Nightly(unittest.TestCase):
    def test_a_node_modules_link_left_by_a_killed_build_is_not_committed(self):
        with tempfile.TemporaryDirectory() as d:
            git = lambda *a: subprocess.run(["git", "-C", d, *a], check=True, capture_output=True, text=True).stdout
            git("init", "-q")
            (Path(d) / ".gitignore").write_text("node_modules/\n")
            (Path(d) / "app").mkdir()
            (Path(d) / "app/a.ts").write_text("1")
            (Path(d) / "app/node_modules").symlink_to("/tmp")
            self.assertEqual(sorted(nightly.changed_files(Path(d))), [".gitignore", "app/a.ts"])
            nightly.commit_tree({"fix_opts": {"author": ("t", "t@t")}}, Path(d), "x", "y")
            self.assertEqual(git("ls-files").split(), [".gitignore", "app/a.ts"])

    def test_every_drawn_suggestion_is_opened(self):
        a, b, c = ({"id": i, "route": "/a", "title": t, "slug": "s"} for i, t in (("1", "x"), ("2", "y"), ("3", "x")))
        with mock.patch.object(ui_track, "check_mock", return_value=None), mock.patch.object(ui_track, "mock_dir"):
            picked, held = ui_track.pick_intents(None, [a, b, c])
        self.assertEqual([x["id"] for x in picked], ["1", "2"])
        self.assertEqual([x["id"] for x, _ in held], ["3"])

    def test_changed_files_keeps_the_first_letter(self):
        with tempfile.TemporaryDirectory() as d:
            git = lambda *a: subprocess.run(["git", "-C", d, "-c", "user.name=t", "-c", "user.email=t@t", *a], check=True, capture_output=True)
            git("init", "-q")
            (Path(d) / "docs").mkdir()
            (Path(d) / "docs/a.md").write_text("1")
            git("add", "-A")
            git("commit", "-qm", "x")
            (Path(d) / "docs/a.md").write_text("2")
            (Path(d) / "z").mkdir()
            (Path(d) / "z/new.md").write_text("3")
            self.assertEqual(sorted(nightly.changed_files(Path(d))), ["docs/a.md", "z/new.md"])

    def test_carried_critical_goes_before_a_new_info(self):
        rows = [{"id": i, "sev": s, "fp": fp, "fields": {}} for i, s, fp in (
            ("new-info", "info", "1" * 10), ("failed-critical", "critical", "2" * 10), ("old-critical", "critical", "3" * 10),
            ("new-critical", "critical", "4" * 10))]
        got = sorted(rows, key=nightly.fix_order({"new-info", "new-critical"}, {"2" * 10: 5}))
        self.assertEqual([r["id"] for r in got], ["new-critical", "old-critical", "new-info", "failed-critical"])   # 실패한 것도 빠지지 않는다

    def test_a_question_is_asked_until_it_is_answered(self):
        q = lambda n, title: f"<!-- QUESTION:{n:03d} -->\n### Q{n}: {title}\n- **Location**: a/B.java:1 (A-I1)\n- **User answer**: _(blank)_\n"
        ledger = {}
        nightly.keep_questions(ledger, "a", ["A-I1", "A-I2"], "## Questions\n\n" + q(1, "Is it so?") + q(2, "Or so?"), 7)
        self.assertEqual(nightly.carry_questions(ledger, 7, 60000), ([], []))              # 이번 이슈가 올린 것은 옮기지 않는다
        bodies, old = nightly.carry_questions(ledger, 8, 60000)
        self.assertEqual((len(bodies), len(old), len(nightly.question_blocks(bodies[0]))), (1, 2, 2))
        self.assertIn("#7", bodies[0])
        nightly.drop_answered(ledger, [{"body": bodies[0].replace("_(blank)_", "B — bug", 1)}])
        self.assertEqual(len(ledger["questions"]), 1)
        nightly.keep_questions(ledger, "a", ["A-I1"], "## Questions\n\nNo open questions.", 8)   # 그 카드를 다시 봐서 나오지 않았다
        self.assertEqual(ledger["questions"], {})

    def test_only_what_a_person_settled_or_an_open_fix_holds_a_finding_back(self):
        hl = {k: {"state": s} for k, s in (("a", "skipped"), ("b", "done"), ("c", "done"), ("d", "resolved"), ("e", "done"))}
        ledger = {"prs": {"1": {"fp": "b", "state": "open"}, "2": {"fp": "c", "state": "closed"}}, "open_fix_fps": ["e"]}
        self.assertEqual(sorted(nightly.blocking(hl, ledger)), ["a", "b", "e"])

    def test_a_finding_marked_by_worth_is_held_as_a_draft(self):
        self.assertIn("§2", nightly.held_by_finding("- **Worth**: `screen-on-sentence`\n"))
        self.assertIn("닫은 까닭", nightly.held_by_finding("- **Fix PR closed**: yes\n"))
        self.assertEqual(nightly.held_by_finding("- **Issue**: x\n"), "")

    def test_a_finding_without_an_id_line_is_kept(self):
        f, = review.parse_findings("<!-- FINDING:001 -->\n### [Defect] Warning: It stops\n- **File**: `a/B.java:3`\n- **Issue**: x\n---\n")
        self.assertTrue(f["id"].startswith("noid_"))
        self.assertIn(f["id"], f["block"])

    def test_every_area_is_picked_and_a_failed_one_comes_first(self):
        ledger = {"cards": {}, "areas": {}, "areas_owed": ["structure"]}
        with mock.patch.object(nightly, "impacted", return_value=(set(), set(), [], {}, [])):
            work = nightly.select_work(ROOT, ledger, "x", "head", mock.Mock(bundle_cards=12), "t")
        names = [n for _u, n in work["areas"]]
        self.assertEqual(sorted(names), sorted([*review.AREAS, review.STRUCTURE]))
        self.assertEqual(names[0], "structure")

    def test_changes_the_actor_did_not_name_go_to_the_next_night(self):
        with tempfile.TemporaryDirectory() as d:
            wt = Path(d)
            for x in ("runs", "findings"):
                (wt / ui_track.UX_DIR / x).mkdir(parents=True)
            (wt / ui_track.UX_DIR / "runs/C1.json").write_text('{"changes": {"#1": "looked"}}')
            (wt / ui_track.UX_DIR / "findings/C1.json").write_text("[]")
            meta = {"groups": {"S": {}, "C1": {"changes": [{"n": "1"}, {"n": "2"}]}, "C2": {"changes": [{"n": "3"}]}}}
            self.assertEqual([c["n"] for c in ui_track.unseen_changes(wt, meta)], ["2", "3"])

    def test_every_changed_screen_gets_a_group(self):
        changes = [{"n": str(i), "title": "t", "files": ["apps/a.js"] * 9, "body": "b" * 900, "sha": "s"} for i in range(30)]
        with tempfile.TemporaryDirectory() as d, mock.patch.object(ui_track, "changed_ui", return_value=changes), \
                mock.patch.object(ui_track, "deployed_upto", return_value=("head", None)), mock.patch.object(ui_track, "not_openable", return_value=0):
            jobs, meta = ui_track.prepare_tasks(Path(d), None, "a", "b", [], lambda *_: None, screens={"target": "t", "user": "u"},
                                                owed=[{**changes[0], "n": "99"}])
            self.assertEqual([len(meta["groups"][g]["changes"]) for g in ("C1", "C2", "C3")], [11, 10, 10])
            self.assertIn("P3", meta["groups"])
            self.assertIn("b" * 900, (Path(d) / ui_track.UX_DIR / "changes/99.md").read_text())

    def test_two_defects_of_one_rule_in_one_file_both_live(self):
        def block(i, title):
            return (f"<!-- FINDING:00{i} -->\n### [Intent] Warning: {title}\n- **ID**: `x_00{i}`\n- **Spec**: `docs/spec/a.md` A-I1\n"
                    f"- **Found at**: `quvi-agent/A.java:1`\n- **Fingerprint**: `fp:0123456789`\n---\n")
        text = block(1, "The range bar loses its values") + block(2, "Hidden slices come back when exported")
        body = "<!-- code-review-unit: u state=done run=r part=1/1 sha=abc -->\n" + text
        claim = "<!-- code-review-claim: x_002 fp={} nonce=n2 -->\n**Claimed**"
        comments = [{"body": body, "author": {"login": "a"}, "createdAt": "2026-12-30T00:00:00Z"}]
        with mock.patch.object(review, "gh_json", lambda *a, **k: {"comments": comments}):
            two = review.load_state(1)[1]
            self.assertEqual(len({nightly.fp_of(f) for f in two}), 2)
            comments.append({"body": claim.format(two[1]["fp"]), "author": {"login": "a"},
                             "createdAt": nightly.datetime.now(nightly.timezone.utc).isoformat()})
            self.assertEqual([f["claim_nonce"] for f in review.load_state(1)[1]], ["", "n2"])   # claim 이 제 것에 붙는다
        for f in two:
            f["issue"] = 1
        _, carried = nightly.build_members(review, two, [], set(), {})
        self.assertEqual(len(carried), 2)
        self.assertFalse(review.same_finding(two[0], two[1], strict=True))

    def test_what_a_fix_leaves_broken_is_filed(self):
        def block(title, path):
            return (f"<!-- FINDING:001 -->\n### [Intent] Critical: {title}\n- **ID**: `left_001`\n- **Spec**: `docs/spec/a.md` A-I1\n"
                    f"- **Spec quote**:\n  > no value goes out\n- **Found at**: `{path}:1`\n- **Issue**: it goes out\n"
                    "- **Verdict**: `confirmed`\n---\n")
        text = block("The export path answers the raw text", "a/B.java") + block("The browse path answers it", "a/Gone.java")
        head, posted, state = nightly.sh("git", "-C", str(ROOT), "rev-parse", "HEAD"), [], {}
        with tempfile.TemporaryDirectory() as d, \
                mock.patch.object(review, "post_comment", lambda issue, body: posted.append(body)):
            (Path(d) / "a").mkdir()
            (Path(d) / "a/B.java").write_text("x")
            job = {"id": "abcd1234", "root": d, "base": head}
            file = lambda: nightly.register_left(review, {"target": 7}, job, text, "https://x/pull/9", state)
            self.assertEqual(file(), ["left_abcd1234_001", "left_abcd1234_002"])
            self.assertEqual(file(), [])                         # 이미 있는 것은 다시 올리지 않는다
        comments = [{"body": b, "author": {"login": "a"}, "createdAt": "2026-12-30T00:00:00Z"} for b in posted]
        with mock.patch.object(review, "gh_json", lambda *a, **k: {"comments": comments}):
            got = review.load_state(7)[1]
        self.assertEqual([(f["id"], f["sev"], f["state"]) for f in got], [("left_abcd1234_001", "critical", "open"), ("left_abcd1234_002", "critical", "open")])
        self.assertNotIn("Path", got[0]["fields"])
        self.assertIn("찾지 못했다", got[1]["fields"]["Path"])      # 자리를 못 찾아도 결과는 남긴다
        self.assertIn("pull/9", got[0]["fields"]["First reported"])
        self.assertIn(head, got[0]["fields"]["Reviewed at"])

    def test_a_pull_request_made_before_the_error_is_found_and_labelled(self):
        made, labelled = [], []

        class R:
            LABEL_FIX = "code-review-fix"
            tempfile = tempfile

            @staticmethod
            def gh(*a, **k):
                if a[:2] == ("pr", "create"):
                    made.append(a)
                    raise SystemExit("gh failed: pr create --base (exit 1)")
                labelled.append(a)

            @staticmethod
            def gh_json(*a, **k):
                return [{"url": "https://x/pull/9"}]
        self.assertEqual(nightly.open_fix_pr(R, "b", "t", "body", True, wait=0), "https://x/pull/9")
        self.assertEqual((len(made), len(labelled)), (1, 1))
        self.assertIn("issues/9/labels", labelled[0][1])

    def test_a_renamed_repository_is_asked_by_its_name_now(self):
        seen = []

        def run(cmd, **kw):
            seen.append((cmd[1], os.environ.get("GH_REPO")))
            return subprocess.CompletedProcess(cmd, 0, "org/new\n" if cmd[1] == "api" else "[]", "")
        with mock.patch.dict(os.environ), mock.patch.object(review.subprocess, "run", run):
            os.environ.pop("GH_REPO", None)
            review.gh_json("issue", "list", "--label", "x")
            review.gh_json("pr", "list", "--label", "x")
        self.assertEqual(seen, [("api", None), ("issue", "org/new"), ("pr", "org/new")])

    def test_nothing_new_after_the_hour_given(self):
        late = datetime(2026, 12, 30, 23, 30, tzinfo=nightly.KST)
        self.assertEqual(nightly.clock_ahead("08:00", late)[:16], "2026-12-31T08:00")
        self.assertEqual(nightly.clock_ahead("08:00", late.replace(hour=1))[:16], "2026-12-30T08:00")
        run = {"fix": {"stopped": "", "queue": [{}, {}]}, "fix_opts": {"until": "2026-01-01T08:00:00+09:00"}, "jobs": []}
        self.assertEqual(nightly.fix_fill(None, run), [])
        self.assertIn("2건", run["fix"]["stopped"])

    def test_queued_comments_are_sent_before_the_last_issue_is_judged(self):
        with tempfile.TemporaryDirectory() as d:
            box, calls = Path(d), []
            (box / "1-7.md").write_text("x")

            class R:
                outbox_dir = staticmethod(lambda: box)

                @staticmethod
                def cmd_flush_outbox(_):
                    calls.append(1)
                    if len(calls) == 2:                     # 처음은 503, 다음에 올라간다
                        (box / "1-7.md").unlink()
            self.assertEqual(nightly.send_queued(R, 7, wait=0), [])
            self.assertEqual(len(calls), 2)

    def test_desktop_and_mobile_screens_are_counted_as_not_opened(self):
        self.assertFalse(set(ui_track.UI_PATHS) & set(ui_track.CANNOT_OPEN))
        self.assertEqual(set(ui_track.UI_PATHS) | set(ui_track.CANNOT_OPEN), set(missed.UI_PATHS))

    def test_recheck_asks_where_the_finding_stands(self):
        now = datetime.now(nightly.KST)
        head = subprocess.run(["git", "-C", str(ROOT), "rev-parse", "HEAD"], capture_output=True, text=True).stdout.strip()
        when = datetime.fromisoformat(nightly.sh("git", "-C", str(ROOT), "show", "-s", "--format=%cI", head))
        self.assertTrue(nightly.needs_recheck({"class": "touched", "anchor": head}, now))
        self.assertFalse(nightly.needs_recheck({"class": "current", "anchor": head}, now))
        elsewhere = {"class": "current", "moved_elsewhere": ["x"], "anchor": head}
        self.assertFalse(nightly.needs_recheck(elsewhere, when + timedelta(days=1)))
        self.assertTrue(nightly.needs_recheck(elsewhere, when + timedelta(days=nightly.ELSEWHERE_EVERY_DAYS + 1)))


class FixPlaces(unittest.TestCase):
    """수정 단계 — 하나가 끝나면 그 자리만 다시 찬다."""

    def fill(self, queue, running=(), wave=3, target_state="OPEN", prior=None, drift=None, checks=(), opts=None, **fx):
        events, claims = [], {}

        class R:
            @staticmethod
            def gh_json(*a, **k):
                if a[:2] == ("issue", "view") and a[2] == "9":
                    return {"state": target_state}
                if a[:2] == ("pr", "list"):
                    return [{"number": i, "statusCheckRollup": c} for i, c in enumerate(checks)]
                return {"updatedAt": "t1", "state": "OPEN", "files": [{"path": "p/opened-later"}]}

            @staticmethod
            def event(issue, kind, f, text, extra=""):
                events.append((issue, kind, f["id"]))
                claims[f["id"]] = extra.replace("nonce=", "")

            @staticmethod
            def load_state(n):
                if n == 9:
                    return {}, [{"id": q["id"], "fp": q["fp"], "claim_nonce": claims.get(q["id"]), "title": "t", "block": "b"} for q in queue], {}
                return {}, prior or [], {}
            fill = staticmethod(lambda text, values: values["since"])
            drift = staticmethod(lambda f, base: drift or {"class": "current"})
        with tempfile.TemporaryDirectory() as d:
            run = {"target": 9, "rundir": d, "prior": [8], "jobs": list(running), "was_open": [q["fp"] for q in queue],
                   "fix_opts": {"wave": wave, **(opts or {})}, "fix": {"queue": list(queue), "refresh": [], "pr_files": {}, "stopped": "", "attempted": 0,
                                                       "errors": [], "pr_top": 100, **fx}}
            (Path(d) / "docs/code_review/fix").mkdir(parents=True)
            with mock.patch.object(nightly, "fix_tree", lambda *a: Path(d)), mock.patch.object(nightly.time, "sleep", lambda s: None), \
                    mock.patch.object(nightly, "release_settled_files", lambda *a: None), \
                    mock.patch.object(nightly, "git_at", lambda *a, **k: "- `abc` fix: x"):
                jobs = nightly.fix_fill(R, run)
                self.prompt = (Path(d) / "docs/code_review/fix/prompt.md").read_text() if jobs else ""
        return [j["item"]["id"] for j in jobs], run["fix"], events

    @staticmethod
    def q(i, path=None):
        return {"type": "fix", "id": f"f{i}", "fp": f"{i:010x}", "path": path or f"p/{i}", "sev": "info", "fresh": False}

    def test_only_the_free_places_are_filled_and_a_running_fix_holds_its_file(self):
        running = [{"id": "r1", "kind": "fix", "item": self.q(1)}, {"id": "r2", "kind": "refresh", "item": {"pr": 5}}]
        got, fx, _ = self.fill([self.q(2, "p/1"), self.q(3), self.q(4)], running)
        self.assertEqual(got, ["f3"])
        self.assertEqual([q["id"] for q in fx["queue"]], ["f2", "f4"])

    def test_the_stage_ends_only_when_nothing_runs(self):
        running = [{"id": "r1", "kind": "fix", "item": self.q(1)}]
        self.assertEqual(self.fill([self.q(2, "p/1")], running)[1]["stopped"], "")
        self.assertIn("1건", self.fill([self.q(2, "p/1")], pr_files={"7": ["p/1"]})[1]["stopped"])

    def test_a_run_whose_issue_a_newer_run_closed_takes_nothing_new(self):
        got, fx, events = self.fill([self.q(1)], target_state="CLOSED")
        self.assertEqual((got, events), ([], []))
        self.assertIn("이어받음", fx["stopped"])

    WAITS = [[{"status": "COMPLETED", "conclusion": "SUCCESS"}, {"status": "QUEUED"}], [{"status": "IN_PROGRESS"}]]
    OVER = [[{"status": "COMPLETED", "conclusion": "FAILURE"}, {"state": "SUCCESS"}], []]

    def test_nothing_new_while_as_many_fix_prs_wait_for_checks_as_the_limit(self):
        got, fx, events = self.fill([self.q(1)], checks=self.WAITS + self.OVER, opts={"checks": 2})
        self.assertEqual((got, events, fx["stopped"], len(fx["queue"])), ([], [], "", 1))
        self.assertIn("2건", fx["waits"])

    def test_fixes_go_on_below_the_limit_without_one_and_when_the_count_cannot_be_read(self):
        for checks, limit in ((self.WAITS + self.OVER, 3), (self.WAITS, 0), (self.WAITS, None), ((), 1)):
            got, fx, _ = self.fill([self.q(1)], checks=checks, opts={"checks": limit}, waits="old")
            self.assertEqual((got, fx["waits"]), (["f1"], ""), (limit, len(checks)))

    def test_a_run_started_before_the_option_has_the_default_limit(self):
        self.assertEqual(self.fill([self.q(1)], checks=self.WAITS * (nightly.CHECKS_WAITING // 2))[0], [])

    def test_a_queue_with_nothing_left_ends_the_stage_however_many_wait(self):
        fx = self.fill([], checks=self.WAITS, opts={"checks": 1})[1]
        self.assertEqual((fx["waits"], bool(fx["stopped"])), ("", True))

    def test_a_count_that_fails_does_not_stop_the_fixes(self):
        def fails(*a):
            raise SystemExit("gh failed: pr list (exit 1)")
        run = {"fix_opts": {"checks": 1}, "fix": {}}
        self.assertEqual(nightly.held_by_checks(mock.Mock(gh_json=fails), run), "")

    def test_a_draft_is_recorded_and_the_drafts_before_it_stay_when_places_are_filled(self):
        fx = {"queue": [], "refresh": [], "opened": [], "errors": [], "pr_files": {}, "stopped": "x", "held": ["old"]}
        run, ledger, R = {"fix": fx, "fix_opts": {}, "jobs": [], "target": 9}, {}, mock.Mock()
        nightly.fix_fill(R, run)
        q = {"id": "f1", "fp": "p", "claim": "c", "sev": "major", "title": "t", "block": "b"}
        with mock.patch.multiple(nightly, changed_files=lambda root: ["x/db/changelog/a.xml"], commit_tree=lambda *a: "s" * 40,
                                 push_branch=lambda *a, **k: None, open_fix_pr=lambda *a: "https://x/pull/7"):
            nightly.record_fix(R, run, ledger, {"item": q, "root": "/none", "branch": "b"}, {"status": "fixed", "summary": "s"},
                               {"f1": {"id": "f1", "state": "claimed", "claim_nonce": "c"}})
        self.assertEqual((fx["opened"], list(ledger["prs"]), R.event.call_args[0][1]), (["https://x/pull/7"], ["7"], "done"))
        self.assertEqual((fx["held"][0], len(fx["held"])), ("old", 2))

    def test_a_held_stage_goes_on_and_says_when_to_ask_again(self):
        run = {"stage": "fix", "wt": "w", "jobs": [], "fix": {"waits": "x"}}
        with mock.patch.object(nightly, "ended_jobs", lambda run: []), mock.patch.object(nightly, "fix_fill", lambda R, run: []), \
                mock.patch.object(nightly, "finish", mock.Mock(side_effect=AssertionError)):
            self.assertEqual(nightly.stage_fix(None, run, {}), ("fix", []))
        for jobs, when in (([], "in 10 minutes"), ([{"id": "a", "kind": "fix", "prompt": "p", "out": "/none", "given": True}], "when a running job ends")):
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                nightly.print_jobs({**run, "jobs": jobs})
            self.assertIn(when, out.getvalue())

    def test_next_ends_when_nothing_runs_and_the_checks_hold_the_stage(self):
        with tempfile.TemporaryDirectory() as d:
            run = {"stage": "fix", "rundir": d, "wt": d, "jobs": [], "agent_jobs": 0, "fix": {"waits": ""}}
            looks = []

            def held(R, run, ledger):
                looks.append(1)
                self.assertLess(len(looks), 3)             # 고치기 전에는 여기서 끝없이 돈다
                run["fix"]["waits"] = "x"
                return "fix", []
            out = io.StringIO()
            with mock.patch.multiple(nightly, NIGHTLY_ROOT=Path(d), CURRENT=Path(d) / "current.json"), \
                    mock.patch.dict(nightly.STAGES, {"fix": held}), contextlib.redirect_stdout(out):
                nightly.advance(None, run, {}, collect_now=True)
                self.assertEqual(len(looks), 1)
                nightly.advance(None, run, {}, collect_now=True)
            self.assertEqual((len(looks), run["stage"]), (2, "fix"))
            self.assertIn("in 10 minutes", out.getvalue())

    def test_what_the_earlier_run_still_fixes_or_has_fixed_is_not_fixed_again(self):
        prior = [{"id": "a", "fp": f"{1:010x}", "fields": {}, "state": "claimed", "note": ""},
                 {"id": "b", "fp": f"{2:010x}", "fields": {}, "state": "done", "note": "**Fixed** https://x/pull/101"}]
        got, fx, events = self.fill([self.q(1), self.q(2), self.q(3), self.q(4, "p/opened-later")], prior=prior)
        self.assertEqual(got, ["f3"])
        self.assertEqual([q["id"] for q in fx["queue"]], ["f1", "f4"])
        self.assertIn((9, "done", "f2"), events)

    def test_the_agent_is_told_what_changed_the_place_since(self):
        self.fill([self.q(1)])
        self.assertEqual(self.prompt, "")
        self.fill([self.q(1)], drift={"class": "touched", "changed": ["p/1"], "anchor": "x"})
        self.assertIn("`abc` fix: x", self.prompt)

    def test_a_running_job_is_not_recorded_until_named_or_written(self):
        with tempfile.TemporaryDirectory() as d:
            (Path(d) / "b.json").write_text("{}")
            run = {"jobs": [{"id": x, "out": f"{d}/{x}.json"} for x in "abc"]}
            self.assertEqual([j["id"] for j in nightly.ended_jobs(run)], ["b"])
            self.assertEqual([j["id"] for j in nightly.ended_jobs({**run, "ended": ["a"]})], ["a"])

    def test_next_records_the_named_job_keeps_the_others_and_prints_only_new_ones(self):
        with tempfile.TemporaryDirectory() as d:
            jobs = [{"id": x, "kind": "fix", "prompt": "p", "root": f"{d}/{x}", "out": f"{d}/{x}.json", "item": self.q(i), "given": True}
                    for i, x in enumerate("ab")]
            for x in "ab":
                (Path(d) / f"{x}.json").write_text("{}")
            run = {"stage": "fix", "rundir": d, "wt": d, "target": 9, "jobs": jobs, "agent_jobs": 0, "fix_opts": {"wave": None},
                   "fix": {k: [] for k in ("opened", "spun_off", "resolved", "failed", "errors")} | {"refreshed": {k: [] for k in ("redone", "closed", "rebased")}}}
            recorded, dropped, out = [], [], io.StringIO()
            new = {"id": "c", "kind": "fix", "prompt": "p", "root": "r", "out": f"{d}/c.json", "item": self.q(3)}
            with mock.patch.multiple(nightly, NIGHTLY_ROOT=Path(d), CURRENT=Path(d) / "current.json", load_ledger=dict, save_ledger=lambda *a: None,
                                     review_module=lambda wt: mock.Mock(load_state=lambda n: ({}, [], {})), drop_tree=lambda r: dropped.append(r.name),
                                     record_fix=lambda R, run, ledger, j, res, state: recorded.append(j["id"]), fix_fill=lambda R, run: [new]):
                nightly.save_run(run)
                with contextlib.redirect_stdout(out):
                    nightly.cmd_next(mock.Mock(ended=["a", "zz"], fix_wave=5, fix_checks=0))
                after = nightly.load_run()
            self.assertEqual((recorded, dropped), (["a"], ["a"]))
            self.assertEqual([j["id"] for j in after["jobs"]], ["b", "c"])
            self.assertTrue(all(j["given"] for j in after["jobs"]))
            self.assertEqual((after["fix_opts"]["wave"], after["fix_opts"]["checks"], after["agent_jobs"]), (5, 0, 1))
            self.assertIn("not running (recorded before, or a wrong id): zz", out.getvalue())
            self.assertIn("1 new jobs, 1 given before and not recorded yet (b)", out.getvalue())
            self.assertNotIn("fix\tb", out.getvalue())


class BuildPlaces(unittest.TestCase):
    """build.py 의 자리."""

    def test_places_follow_cpu_and_memory(self):
        with mock.patch.dict(os.environ):
            os.environ.pop("NIGHTLY_BUILD_SLOTS", None)
            self.assertEqual([build.slots(x) for x in ((1, 16), (8, 16), (8, 64), (32, 16), (2, 1))], [1, 4, 4, 4, 1])

    def test_two_builds_take_two_places_and_one_tree_only_one(self):
        with tempfile.TemporaryDirectory() as d:
            cache, log = Path(d), Path(d) / "log"
            code = ("import sys,time;sys.path.insert(0,sys.argv[1]);import build;from pathlib import Path\n"
                    "c=Path(sys.argv[2])\n"
                    "with build.turn(c,sys.argv[3],'m',sys.argv[4],2,poll=.02) as s:\n"
                    " open(c/'log','a').write(f'+{sys.argv[3]}{s} ');time.sleep(.5);open(c/'log','a').write(f'-{sys.argv[3]}{s} ')\n")
            ps = [subprocess.Popen([sys.executable, "-c", code, str(HERE), d, tree, what]) for tree, what in (("a", "1"), ("a", "2"), ("b", "1"), ("c", "1"))]
            self.assertEqual([p.wait() for p in ps], [0] * 4)
            now, places, most = {}, set(), 0
            for x in log.read_text().split():
                tree, place = x[1], x[2]
                if x[0] == "+":
                    self.assertNotIn(tree, now)
                    self.assertNotIn(place, now.values())
                    now[tree] = place
                    most = max(most, len(now))
                else:
                    now.pop(tree)
            self.assertEqual(most, 2)
            self.assertEqual(list((cache / "queue").glob("*")), [])

    def test_the_line_goes_by_who_asked_first_and_skips_the_dead(self):
        with tempfile.TemporaryDirectory() as d:
            gone = subprocess.Popen(["true"])
            gone.wait()
            for pid, asked in ((os.getpid(), 5), (os.getppid(), 3), (gone.pid, 1)):
                (Path(d) / str(pid)).write_text(str(asked))
            self.assertFalse(build.first_in_line(Path(d), os.getpid()))
            self.assertTrue(build.first_in_line(Path(d), os.getppid()))
            self.assertFalse((Path(d) / str(gone.pid)).exists())


if __name__ == "__main__":
    unittest.main()
