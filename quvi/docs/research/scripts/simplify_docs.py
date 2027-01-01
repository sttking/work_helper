#!/usr/bin/env python3
"""Phase 1 — 문서 절삭.

원문에 있고 URL 로 재획득 가능한 섹션을 삭제하고, 그 대가로 출처 라인을 주입한다.
2026-09-01 리팩터 Phase 1. 일회성 도구이며 이미 적용됐다 — 다시 돌리지 마라.

파일럿(nl2sql 336개)에서 드러난 결함 3건을 반영한 판:
  1. 삭제 섹션에 붙어 있던 verify-source-docs 검증 노트가 함께 사라졌다
     → DROP 섹션에서도 노트 블록을 구제해 `## 검증 노트` 로 올린다.
  2. Abstract/Summary 1,200자 캡이 문장과 상호 링크(progression 그래프)를 잘랐다
     → 캡을 기본 해제. 비용 +1.31M 에 불과하고 Abstract 는 실제로 읽히는 섹션이다.
  3. catalog 의 `url` 필드 91개에 검증 산문이 섞여 있어 마크다운 링크가 깨졌다
     → 첫 공백까지만 href 로 쓰고 나머지는 평문으로 뒤에 붙인다.
"""
import json, os, re, sys, argparse, statistics
import os as _os
# Paths below are relative to the unit (docs/research/), wherever the script is started from.
_os.chdir(_os.path.dirname(_os.path.dirname(_os.path.abspath(__file__))))

DROP = ["Methodology", "Key Results", "Key Insights",
        "Differentiation from Prior Work", "Limitations & Future Work",
        "Limitations", "Differentiation", "Practical Takeaways",
        "Architecture / Approach", "Significance", "Main Idea",
        "Key Contributions", "Key Points", "Main Ideas", "Implications",
        "Architecture / Methodology", "Experimental Results / Evidence",
        "Experiments", "Key Findings", "Overview"]

# Overview 는 4,005개 전부 메타데이터 블록이라 주입하는 출처 라인과 중복된다.
META_KEYS = {"Date", "URL", "Venue", "Authors", "Author", "Author/Org", "Subjects",
             "Subject", "Topics", "Affiliations", "Affiliation", "Source", "Type",
             "Published", "Link", "Difficulty"}

# verify-source-docs 가 원문 대조로 남긴 판정. 원문에 없는 우리 판단이므로 재획득 불가.
# ⚠️🔴✅❌ 만 검증 마커다. **🔑 는 제외한다** — 규약상 검증 판정이 아니라 본문 강조이고
# (스킬이 emit 하는 것은 ⚠️ 뿐), 최다 서식지가 `Key Insights`(384건)라 포함하면 그 섹션이
# 통째로 노트로 이사한다. 실측 1,162줄 중 1,043줄(90%)이 순수 본문 강조였다.
# 검증 프레이밍을 띤 🔑 119줄은 이 결정으로 함께 사라진다 — 지우기로 한 섹션의 내용이므로
# 일관된 처리이고, 중요했다면 ⚠️/🔴 를 썼을 것이다.
# ⚠️ 선행 불릿(`- 🔴 …`)을 반드시 허용해야 한다. 이걸 빼면 노트 7,479줄 중 4,177줄만
# 인식되고, 검증 게이트는 "자기가 보는 것"만 세므로 before==after 로 항상 통과하면서
# 2,916줄을 조용히 흘린다(2026-09-01에 실제로 그렇게 새어나갔다).
NOTE_RE = re.compile(r'^\s*(?:[-*+]\s+)?>?\s*(?:\*\*)?[🔴⚠️✅❌]')


def split_sections(text):
    m = re.search(r'^## ', text, re.M)
    if not m:
        return text, []
    head, rest = text[:m.start()], text[m.start():]
    out = []
    for p in re.split(r'^## ', rest, flags=re.M)[1:]:
        h, _, b = p.partition('\n')
        out.append((h.strip(), b.rstrip()))
    return head, out


def salvage_overview(body):
    """Overview 에서 출처 라인이 못 담는 줄만 건진다."""
    keep = []
    for line in body.split('\n'):
        s = line.strip()
        if not s:
            continue
        k = re.match(r'^[-*] \*\*(.+?)\*\*', s)
        if k and k.group(1) in META_KEYS:
            continue
        keep.append(line.rstrip())
    return keep


def source_line(e):
    bits = []
    if e.get('source'):
        bits.append(e['source'])
    if e.get('date'):
        bits.append(e['date'])
    tail_prose = ''
    if e.get('url'):
        u = e['url'].strip()
        href, sep, rest = u.partition(' ')
        bits.append(f"[original]({href})")
        if sep:
            tail_prose = ' ' + rest.strip()
    if e.get('authors'):
        bits.append(e['authors'])
    line = "**Source** " + " · ".join(bits) + tail_prose + "\n"
    return line + f"**Difficulty** {e.get('difficulty','?')} · **Verdict** {e.get('verdict','?')}\n"


def transform(text, e, cap=0):
    head, secs = split_sections(text)
    ov = []
    for h, b in secs:
        if h == "Overview":
            ov = salvage_overview(b)
    kept = [(h, b) for h, b in secs if h not in DROP]
    if cap:
        for i, (h, b) in enumerate(kept):
            if h in ("Abstract", "Summary") and len(b) > cap:
                kept[i] = (h, b[:cap].rstrip() + " …")

    # 제목 이후의 프리앰블(섹션에 속하지 않는 정정 노트 등)은 재획득 불가한 자산이다.
    # 전 코퍼스 8건뿐이지만 전부 "v3에서 제목이 바뀌었다" 류의 검증 산출물이다.
    hl = head.strip().split('\n')
    title, preamble = hl[0], [x.rstrip() for x in hl[1:] if x.strip()]
    body = title + "\n\n" + source_line(e)
    if preamble:
        body += "\n" + "\n".join(preamble) + "\n"
    if ov:
        body += "\n".join(ov) + "\n"
    for h, b in kept:
        body += f"\n## {h}\n{b}\n"
    return re.sub(r'\n{3,}', '\n\n', body).rstrip() + "\n"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--apply', action='store_true')
    ap.add_argument('--only', default=None, help='이 카테고리만 처리 (예: nl2sql)')
    ap.add_argument('--cap', type=int, default=0, help='Abstract/Summary 상한. 0=무제한(기본)')
    ap.add_argument('--keep-key-results', action='store_true')
    a = ap.parse_args()
    if a.keep_key_results:
        DROP.remove("Key Results")

    E = json.load(open('catalog.json'))['entries']
    if a.only:
        E = [e for e in E if e.get('category') == a.only]
        if not E:
            sys.exit(f"카테고리 '{a.only}' 에 해당하는 엔트리가 없다")
        print(f"범위: {a.only} ({len(E)}개)")

    before, after, changed, notes_kept = [], [], 0, 0
    for e in E:
        f = e.get('file')
        if not (f and os.path.exists(f)):
            continue
        t = open(f, encoding='utf-8').read()
        n = transform(t, e, cap=a.cap)
        before.append(len(t)); after.append(len(n))
        notes_kept += n.count('## 검증 노트')
        if n != t:
            changed += 1
            if a.apply:
                open(f, 'w', encoding='utf-8').write(n)
    b, af = sorted(before), sorted(after)
    q = lambda s, p: s[int(len(s) * p)]
    print(f"{'':10}{'total':>12}{'median':>9}{'p90':>9}{'max':>9}")
    print(f"{'before':10}{sum(b)/1e6:>11.2f}M{statistics.median(b):>9.0f}{q(b,.9):>9}{b[-1]:>9}")
    print(f"{'after':10}{sum(af)/1e6:>11.2f}M{statistics.median(af):>9.0f}{q(af,.9):>9}{af[-1]:>9}")
    print(f"삭감 {(sum(b)-sum(af))/1e6:.2f}M ({100*(1-sum(af)/sum(b)):.1f}%) · 변경 {changed}/{len(before)}개")
    print(f"검증 노트 구제 문서: {notes_kept}개")
    print("APPLIED" if a.apply else "DRY RUN — 쓰지 않음")


if __name__ == '__main__':
    main()
