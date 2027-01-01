#!/usr/bin/env python3
"""`docs/spec/ui_glossary.md` 의 표기 규약이 실제로 지켜지는지 대조한다.

표는 두 방향으로 구속한다 — 화면 문자열과 `docs/spec/` 산문.
어느 쪽도 컴파일러가 보지 않으므로, 한 이름이 갈리면 아무도 모르는 채로 배포된다.

화면 문자열은 `quring-web` 의 `frontend/src/i18n/<언어>.json` 이다. 어느 key 의 낱말이 제품 어휘가 아니면 최상위
`"$notTerm": {key: [낱말…]}` 에 밝힌다.

    python3 script/check_glossary.py        # 대조 (위반 있으면 exit 1)
    python3 script/check_glossary.py -v     # 읽어낸 표기·금지어를 전부 출력

⚠️ <b>이 검사는 모듈 안에 못 산다.</b> 표는 `docs/` 에 있고 구속 대상은 `quring-web` 의
화면과 `quvi-data`·`docs/spec` 의 글이다. 어느 모듈도 이 셋을 다 보지 못한다 — repo 층의 property 다.

⚠️ <b>금지어에 붙는 괄호 한정이 이 검사의 중심이다.</b> 표의 '쓰지 않는 말' 은 그 낱말을
통째로 금지하지 않는다 — `Log(Audit Log·Slow Log 는 다른 것)` 처럼 한정이 붙으면 그 낱말이
다른 것을 가리키는 자리는 정상이다. 그래서 여기서는 <b>한정 없는 금지어만</b> 센다.
한정을 새로 붙일 때는 반대 방향(화면·code 가 그 낱말을 옳게 쓰는 자리)을 함께 볼 것.

⚠️ <b>"0건" 을 작동 증거로 믿지 말 것.</b> 아무 spec 한 줄에 금지어를 심어 그 줄이 짚히는지
보고 되돌려라. 순회 범위(아래 상수)를 줄이면 0 은 조용히 무의미해진다.

⚠️ <b>영문 금지어의 대소문자 구분은 일부러 켜 둔 것이다.</b> 끄면 곧바로 오탐이 쏟아진다 —
`Field`(label)와 `field`(JS 식별자·`data-field`), `Subject`(금지어)와 `Execute as subject`(표기)가
한 낱말이 된다(실측 73건, 거의 전부 오탐). 대신 대소문자만 다른 진짜 위반은 이 검사가 못 본다.

⚠️ <b>「화면 골격의 공통어」 표의 금지어는 여기서 세지 않는다 — 셀 수 없다.</b> 그 표의 금지어는
낱말이 아니라 <b>자리</b>에 걸린다: `Start` 는 *시작 시각 열 머리* 로 쓰지 말라는 것이지 'Start Test'
button 을 막는 것이 아니고, `Execute` 는 *실행 button* 이름이지 `Execute as subject` 를 막지 않는다.
평평한 문자열 순회로 재면 실제로 그 둘이 전부 오탐으로 나온다(확인함). 자리를 아는 것은 사람뿐이다.
제품 어휘 표의 금지어만 여기서 센다 — 그쪽은 낱말에 걸린다.

⚠️ <b>표기 자체의 대소문자는 `CASE_CHECKED_TERMS` 의 것만 본다.</b> 화면 문자열 파일에서 그 낱말이
소문자로 적히면(`pull request`·`test case`) 위반이다. 표의 모든 표기를 세지 않는 것은 일반어와 겹치는 낱말
(`Node`·`Version`·`Context`·`Model`·`Memory`·`Session` …)이 수백 건의 오탐을 내기 때문이다 — 일반어와 겹치지 않는
표기만 이 집합에 더한다.

⚠️ <b>은퇴한 이름은 한정이 붙어도 센다.</b> 금지어 칸의 괄호가 `(은퇴한 이름…)` 으로 시작하면 그 낱말은 옛 제품 어휘다 —
괄호 뒤의 말(`LLM 의 model 은 다른 것`)은 소문자·다른 낱말로 쓰는 다른 뜻을 가리킬 뿐, 표기 그대로의 낱말을 다시 쓸 자리는
없다. 그래서 표에 적힌 대소문자 그대로(복수형 포함) spec 산문·화면·문자열 파일에서 센다. 같은 철자가 고유명(`Model Context
Protocol`)이면 `PROPER_NAMES` 에, 문자열 파일에서 다른 뜻(LLM 의 `Model name`, DOM 의 `Element`)이면 그 key 의 `$notTerm` 으로
빼낸다.

⚠️ <b>번역·음차는 여기서 못 본다.</b> `Trajectory` 를 `궤적` 으로 적는 것은 금지어 표에
없으므로 이 검사가 잡지 못한다. 그건 사람이 표를 읽고 판정할 일이다.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from functools import lru_cache
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GLOSSARY = ROOT / "docs/spec/ui_glossary.md"
SPEC_DIR = ROOT / "docs/spec"
# `docs/` 의 나머지(deployment·db_migration·tool_authoring …)는 대상이 아니다 — 표가 스스로
# "`docs/spec/` 산문의 정본" 이라고 범위를 긋는다. 넣으면 곧바로 오탐이 난다:
# `/write-db-changeset 스킬` 은 Claude Code slash command 이고 `Field descriptions` 는 tool
# schema 의 field 다 — 제품 어휘가 아니다.
# 화면 문자열 파일 — 사람이 고르는 언어마다 `<언어>.json` 한 벌, key 는 평평한 문자열이다.
WEB_STRINGS_DIR = ROOT / "quvi-web/frontend/src/i18n"
WEB_STRINGS_FILE_RE = re.compile(r"([a-z]{2})\.json$")
# 표기는 code 의 산문에도 걸린다 — 주석·javadoc·로그·예외 메시지·LLM 에 나가는
# 프롬프트/도구 설명 (`CLAUDE.md` Coding Conventions).
CODE_ROOTS = (
    (ROOT / "quvi-data/src/main/java", (".java",)),
    (ROOT / "quvi-data/src/test/java", (".java",)),
    (ROOT / "quvi-web/src/main/java", (".java",)),
    (ROOT / "quvi-web/src/test/java", (".java",)),
    # quring-web 의 화면 code — 문자열은 위 문자열 파일에 있고 여기 남는 한국어는 주석뿐이라 주석을 본다.
    (ROOT / "quvi-web/frontend/src", (".ts", ".tsx", ".css")),
    (ROOT / "quvi-data/src/main/resources/seed", (".yaml", ".prompt", ".md")),
    # ⛔ `quvi-data/src/main/resources/db/changelog` 는 넣지 않는다. 거기 주석에도 옛 이름이
    #    남아 있지만(궤적·감사 기록·단위 불일치 등 9곳) <b>배포된 changeset 은 고칠 수 없다</b>
    #    — checksum 검증이 걸려 있고, 틀리면 배포처가 기동에 실패한다(`CLAUDE.md`).
    #    넣으면 매 PR 이 고칠 수 없는 위반을 보게 되고, KNOWN 으로 덮으면 "고쳐지면 지워라"
    #    규약이 영영 성립하지 않는 줄만 쌓인다.
)
# scan_code 가 건너뛰는 자리 — 벤더링한 library 뿐이다.
CODE_SKIP = ("vendor", "libs")
# code 의 <b>주석</b>에서 세는 영어 은퇴 이름 — `CLAUDE.md` 의 은퇴 목록에서 code 의 이름과 부딪히는 둘을 뺀 것이다.
# `Origin` 은 HTTP header 이자 record 이름(`ColumnOrigin.Origin`)이고 `Clip` 은 JS 전역(`window.Clip`)이라
# 주석에서도 그 이름을 가리킨다. 문자열 literal 은 세지 않는다 — 옛 행을 심는 fixture(`'Note'`)가 거기 산다.
CODE_RETIRED_EN = ("Note", "Notes", "Alchemist", "Unstructured", "Custom Report")
# 주석과, 주석으로 잘못 읽히지 않게 먼저 걷어 낼 문자열 literal — 앞의 것이 이긴다(`"https://…"` 는 문자열이다).
CODE_COMMENT_RE = re.compile(
    r'"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\'|(//[^\n]*|/\*.*?\*/|<!--.*?-->)', re.DOTALL)
YAML_COMMENT_RE = re.compile(r"^[ \t]*(#[^\n]*)", re.MULTILINE)

# ⛔ 늘리는 것이 아니라 줄이는 것이다. 고쳐서 그 낱말이 사라지면 이 검사가 "고쳤으니
#    지워라" 며 실패한다 — 그때 그 줄을 지운다. 더하려거든 <b>왜 지금 못 고치는지</b>를
#    함께 적는다.
#
# 지금 남은 것은 전부 <b>사람이 읽는 한국어 문장</b>이다 — 그 안에서 영어 표기를 쓸지는
# 어휘 문제가 아니라 UX 결정이라 이 정리의 범위 밖이다. 그리고 한국어 test 메서드 이름은
# 산문이 아니라 식별자다(`Trajectory이_없으면` 처럼 조사가 깨진다).
KNOWN: set[tuple[str, str]] = {
    # (file, 그 file 에서 눈감아 주는 금지어) — file 통째가 아니라 낱말 하나만 뺀다.
    ("quvi-data/src/test/java/com/daquv/quvi/service/eval/TrajectoryEvaluatorTest.java", "기대 호출"),
    # 제품 License 가 아니라 DB 벤더 driver 의 사용 조건(IBM IPLA·SAP 상용)이다 — 고칠 위반이 아니라 다른 낱말이라
    # 이 줄은 지워질 날이 없다. 표에 괄호 한정을 붙이면 기계가 `라이선스` 를 아예 세지 않게 되어 이 file 하나만 뺀다.
    ("quvi-data/src/main/java/com/daquv/quvi/entity/DbType.java", "라이선스"),
}

# 화면 문자열에서 대소문자까지 대조하는 제품 어휘 — 일반어와 철자가 겹치지 않아 소문자 표기가 곧 위반인 것.
# 소문자가 다른 뜻이면(은행의 지점 `branch`) 그 key 를 `$notTerm` 에 적는다.
CASE_CHECKED_TERMS = ("Branch", "Pull Request", "Eval Case", "Eval Run", "Universe", "Audit Log",
                      "Assignment Condition", "Auto-close Rule", "Column Hint", "Access Rule", "Announcement",
                      "Inquiry Purpose", "Data Endpoint")

# 은퇴한 이름과 철자가 겹치는 고유명 — 산문에서 이 구절을 먼저 걷고 센다.
PROPER_NAMES = ("Model Context Protocol",)
RETIRED_MARK = "은퇴한 이름"

# 표가 대상으로 삼지 않는 것 — 표 자신과 작성법.
SPEC_SKIP = {"ui_glossary.md", "AGENTS.md"}
def load_table(text: str):
    """제품 어휘 표와 화면 골격 표를 읽어 (표기집합, 한정없는금지어→표기) 둘을 돌려준다."""
    product, skeleton = text.split("## 화면 골격", 1)

    def rows(part: str):
        out = []
        for line in part.splitlines():
            if not line.startswith("|"):
                continue
            cells = [c.strip() for c in line.split("|")[1:-1]]
            if len(cells) < 3 or cells[0] in ("표기", "자리") or set(cells[0]) <= set("- "):
                continue
            out.append(cells)
        return out

    terms, bans = set(), {}
    for cells in rows(product):
        for t in cells[0].split("/"):
            terms.add(t.strip())
        for ban in cells[2].split(","):
            ban = ban.strip()
            # 괄호 한정이 붙은 금지어는 '그 자리에서만 금지' 이므로 기계가 세지 않는다.
            # 한글은 두 글자로도 낱말이 선다(궤적·후보). 영문만 3자 미만을 버린다 —
            # 짧은 영문은 다른 낱말 안에 너무 자주 박힌다.
            floor = 3 if re.match(r"^[A-Za-z]", ban) else 2
            if ban and "(" not in ban and len(ban) >= floor:
                bans[ban] = cells[0]
            elif "(" in ban and ban.split("(", 1)[1].strip().startswith(RETIRED_MARK):
                # 은퇴한 이름 — 한정이 붙어도 표기 그대로(와 그 복수형)를 센다.
                name = ban.split("(", 1)[0].strip()
                bans[name] = cells[0]
                if re.match(r"^[A-Za-z]", name) and not name.endswith("s"):
                    bans[name + "s"] = cells[0]
    return terms, bans, rows(skeleton)


@lru_cache(maxsize=None)
def word_re(ban: str) -> re.Pattern:
    # 낱말 사이의 공백은 줄바꿈일 수 있다 — spec 산문은 100자 근처에서 접히므로, 공백 하나로만
    # 찾으면 두 낱말짜리 금지어가 접힌 자리에 숨는다(`실행 주체로\n  실행` 이 실제로 그랬다).
    body = r"\s+".join(re.escape(part) for part in ban.split())
    if re.match(r"^[A-Za-z]", ban):
        return re.compile(r"(?<![A-Za-z_`])" + body + r"(?![A-Za-z_`])")
    return re.compile(body)


@lru_cache(maxsize=None)
def first_word(ban: str) -> str:
    return ban.split()[0]


def find_all(ban: str, text: str):
    # word_re 는 첫 낱말을 글자 그대로 품는다 — 그것이 없는 글에는 맞을 수 없다. 부분 문자열 찾기가 정규식보다 훨씬 싸다.
    return word_re(ban).finditer(text) if first_word(ban) in text else ()


def found(ban: str, text: str) -> bool:
    return first_word(ban) in text and word_re(ban).search(text) is not None


def without_proper_names(text: str) -> str:
    # 자리(줄 번호)를 지키려고 같은 길이의 공백으로 덮는다.
    for name in PROPER_NAMES:
        text = text.replace(name, " " * len(name))
    return text


def scan_spec(bans):
    hits = []
    for path in sorted(SPEC_DIR.rglob("*.md")):
        if path.name in SPEC_SKIP:
            continue
        text = without_proper_names(path.read_text(encoding="utf-8"))
        for ban, term in bans.items():
            for m in find_all(ban, text):
                line = text.count("\n", 0, m.start()) + 1
                hits.append((f"{path.relative_to(ROOT)}:{line}", ban, term))
    return hits


def load_json_strings(path: Path):
    """key → (문장, 그 key 의 not-term 낱말 집합). 최상위 `$notTerm` 은 `{key: [낱말…]}` 다."""
    data = json.loads(path.read_text(encoding="utf-8"))
    not_terms = data.get("$notTerm", {})
    return {k: (v, set(not_terms.get(k, ()))) for k, v in data.items() if not k.startswith("$")}


def scan_i18n(terms, bans, skeleton_rows):
    """화면 문자열 파일. 셋을 센다 —
    (1) 어느 언어의 문장이든 한정 없는 금지어를 쓰지 않는다,
    (2) 영어 문장에 든 제품 어휘는 다른 언어 문장에도 그 표기 그대로 든다(번역하지 않는다),
    (3) 영어 문장이 화면 골격의 표기 하나뿐이면 한국어 문장은 표의 한국어 표기다(동의어를 만들지 않는다)."""
    hits = []
    skeleton_ko = {}
    for cells in skeleton_rows:
        if len(cells) < 4:
            continue
        for en, ko in zip(cells[1].split("/"), cells[3].split("/")):
            skeleton_ko[en.strip()] = ko.strip()
    files = {}
    for path in sorted(WEB_STRINGS_DIR.glob("*.json")):
        m = WEB_STRINGS_FILE_RE.match(path.name)
        if m:
            files[m.group(1)] = path
    # 복수형(`Branches`)도 같은 표기다 — 앞머리까지 표기 그대로여야 한다.
    def plural_re(t: str, flags: int = 0) -> re.Pattern:
        body = r"\s+".join(re.escape(w) for w in t.split())
        return re.compile(r"(?<![A-Za-z_`])" + body + r"(?:es|s)?(?![A-Za-z_`])", flags)

    # 영어 문장이 복수형만 쓰면(`Notifications go …`) 단수 표기로 찾아서는 번역된 자리가 안 짚힌다.
    term_res = {t: plural_re(t) if re.match(r"^[A-Za-z]", t) else word_re(t) for t in terms if t}
    case_res = {t: plural_re(t, re.IGNORECASE) for t in CASE_CHECKED_TERMS if t in terms}
    loaded = {lang: load_json_strings(path) for lang, path in files.items()}
    for lang, entries in loaded.items():
        rel = files[lang].relative_to(ROOT)
        for key, (value, not_terms) in entries.items():
            for ban, term in bans.items():
                if ban in not_terms or ban.rstrip("s") in not_terms:
                    continue
                if found(ban, value):
                    hits.append((f"{rel} {key}", f"{ban} — {value!r}", term))
            for term, rx in case_res.items():
                if term in not_terms:
                    continue
                for m in rx.finditer(value):
                    if not m.group(0).startswith(term):
                        hits.append((f"{rel} {key}", f"{term!r} 의 대소문자 — {m.group(0)!r} in {value!r}", term))
                        break
    en = loaded.get("en", {})
    for lang, entries in loaded.items():
        if lang == "en":
            continue
        rel = files[lang].relative_to(ROOT)
        for key, (en_value, not_terms) in en.items():
            if key not in entries:
                continue  # 빠뜨림은 여기서 세지 않는다
            value = entries[key][0]
            # 영어 문장이 화면 골격의 표기 하나뿐이면(`Actions`) 그 한국어 표기는 아래 골격 대조가 정한다.
            for term, rx in ({} if en_value in skeleton_ko else term_res).items():
                if term in not_terms or not rx.search(en_value):
                    continue
                if not rx.search(value):
                    hits.append((f"{rel} {key}", f"제품 어휘 {term!r} 가 옮겨졌다 — {value!r}", term))
            if lang == "ko" and en_value in skeleton_ko and value != skeleton_ko[en_value]:
                hits.append((f"{rel} {key}", f"{en_value!r} 의 한국어 표기는 {skeleton_ko[en_value]!r} — {value!r}",
                             en_value))
    return hits


def scan_code(bans):
    """code·seed 의 산문. 한국어 금지어는 전부, 영어는 <b>은퇴 이름만 주석에서</b> 본다 — 영어 금지어는 Java 어휘와
    부딪힌다(`Pattern` 은 java.util.regex, `Entity` 는 @Entity, `Formula`·`Base`·`Field` 는 class 이름)."""
    ko = {b: t for b, t in bans.items() if not re.match(r"^[A-Za-z]", b)}
    retired = {name: word_re(name) for name in CODE_RETIRED_EN}
    hits, seen_files = [], set()
    for root, exts in CODE_ROOTS:
        if not root.is_dir():
            continue
        for path in sorted(root.rglob("*")):
            if not path.is_file() or path.suffix not in exts:
                continue
            if any(s in path.parts for s in CODE_SKIP):
                continue
            rel = str(path.relative_to(ROOT))
            text = path.read_text(encoding="utf-8", errors="ignore")
            for ban, term in ko.items():
                for m in find_all(ban, text):
                    seen_files.add((rel, ban))
                    if (rel, ban) in KNOWN:
                        continue
                    line = text.count("\n", 0, m.start()) + 1
                    hits.append((f"{rel}:{line}", ban, term))
            for start, comment in comments(path.suffix, text):
                for name, rx in retired.items():
                    for m in rx.finditer(comment):
                        line = text.count("\n", 0, start + m.start()) + 1
                        hits.append((f"{rel}:{line}", name, "은퇴한 이름"))
    return hits, KNOWN - seen_files


def comments(suffix: str, text: str):
    """(file 안 시작 위치, 주석 본문). `.prompt`·`.md` 는 주석 문법이 없어 내지 않는다."""
    if suffix == ".yaml":
        return [(m.start(1), m.group(1)) for m in YAML_COMMENT_RE.finditer(text)]
    if suffix in (".java", ".js", ".html"):
        return [(m.start(1), m.group(1)) for m in CODE_COMMENT_RE.finditer(text) if m.group(1)]
    return []


def scan_table_self(terms, bans, skeleton_rows):
    """표가 자기 자신을 어기는 자리 — 금지어가 다른 표기이거나, 두 표가 서로를 어긴다."""
    hits = []
    for ban, term in bans.items():
        clash = [t for t in terms if t != term and word_re(ban).search(t)]
        if clash:
            hits.append((ban, term, f"다른 표기 {clash} 와 겹치는데 한정이 없다"))
    for cells in skeleton_rows:
        for label in cells[1].split("/"):
            label = label.strip()
            if label in bans:
                hits.append((label, bans[label], f"화면 골격의 표기인데 제품 어휘가 금지한다"))
    return hits


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("-v", "--verbose", action="store_true")
    args = ap.parse_args()

    terms, bans, skeleton_rows = load_table(GLOSSARY.read_text(encoding="utf-8"))
    if args.verbose:
        print(f"표기 {len(terms)}개, 한정 없는 금지어 {len(bans)}개")
        for ban, term in sorted(bans.items()):
            print(f"  {ban!r} → {term}")

    self_hits = scan_table_self(terms, bans, skeleton_rows)
    spec_hits = scan_spec(bans)
    code_hits, healed = scan_code(bans)
    i18n_hits = scan_i18n(terms, bans, skeleton_rows)

    if self_hits:
        print(f"\n❌ 표가 자기 자신을 어기는 자리 {len(self_hits)}개")
        for ban, term, why in self_hits:
            print(f"  {ban!r} ({term}) — {why}")
    if spec_hits:
        print(f"\n❌ spec 산문이 쓴 한정 없는 금지어 {len(spec_hits)}개")
        for where, ban, term in spec_hits:
            print(f"  {where}  {ban!r} → {term}")
    if i18n_hits:
        print(f"\n❌ 화면 문자열 파일의 표기 위반 {len(i18n_hits)}개")
        for where, what, term in i18n_hits:
            print(f"  {where}  {what} → {term}")

    if code_hits:
        print(f"\n❌ code·seed 의 산문이 쓴 한정 없는 금지어 {len(code_hits)}개")
        for where, ban, term in code_hits:
            print(f"  {where}  {ban!r} → {term}")
    if healed:
        print(f"\n❌ 고쳐졌는데 KNOWN 에 남아 있는 줄 {len(healed)}개 — 그 줄을 지운다")
        for entry in sorted(healed):
            print("  " + "  ".join(entry))

    if self_hits or spec_hits or code_hits or healed or i18n_hits:
        print("\n낱말이 정말 다른 것을 가리킨다면 표의 금지어에 괄호 한정을 붙인다 —"
              " 그 자리를 고치는 것이 아니라.")
        return 1

    print("✅ 표기 위반 없음")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except BrokenPipeError:
        # `| head` 로 잘라 볼 때 crash 처럼 보이지 않게 한다.
        sys.exit(1)
