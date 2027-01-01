#!/usr/bin/env python3
"""Phase 2+3 — 문서를 요약과 progression 둘로 만든다.

이 저장소의 가치는 **요약**과 **progression 이 드러내는 관련 문서** 둘이고, 그 밖은
비용이다. 따라서 남는 섹션은 `Abstract`/`Summary` 와 `Progression` 뿐이며
`Relevance to QUVI`(중앙 2,399자 / 총 9.6M)는 제거한다 — PA 의 사본이라 제품이 움직이면
4,005군데가 동시에 썩고, 그 유지비가 propagation drain loop 이었다. 큐레이션 판정의
근거로는 쓰되 문서에 남기지 않는다.

리팩터의 명제상 이 저장소의 가치는 요약과 **progression 이 드러내는 관련 문서** 둘인데,
그래프(27,324 엣지)는 catalog.json 에만 있고 문서에서는 40% 만 보였다. 이 스크립트가
그 격차를 없앤다 — 문서를 열면 앞뒤 계보가 보이고, catalog 조회가 필요 없어진다.

설계 결정 셋:
  1. **note 를 유지한다.** 없이 링크만 나열하면 잘린 제목의 벽이 되어 읽히지 않는다.
     실질 note 는 19,355개 평균 83자로, "MAC-SQL splits DIN-SQL's 4 modules into 3
     agents" 같은 계보 서술 그 자체다.
  2. **이력성 note 는 버린다.** 25%(6,339개 / 372k자)가 `prose-link materialized
     (progression_drift …)` 류로, 엣지가 *어떻게 만들어졌는지*에 대한 도구 작업 로그이지
     관계 설명이 아니다. 엣지는 남기고 note 만 뗀다.
  3. **계보(prev/next/rival)를 먼저, 각 항목 한 줄.** 나머지 종류는 뒤에 모아 한 줄에
     나열한다 — peer/see_also 는 개수가 많고 관계 서술의 밀도가 낮다.

기존 `## Related Posts` 는 이 섹션으로 대체한다(1,422개 중 160개는 이미 빈 껍데기였고,
링크는 materialize_prose_links.py 가 이미 그래프로 승격시켰다).
"""
import json, os, re, sys, argparse, collections, statistics
import os as _os
# Paths below are relative to the unit (docs/research/), wherever the script is started from.
_os.chdir(_os.path.dirname(_os.path.dirname(_os.path.abspath(__file__))))

LINEAGE = ['predecessor', 'successor', 'rival_camp']
ABBR = {'predecessor': 'prev', 'successor': 'next', 'rival_camp': 'rival',
        'peer': 'peer', 'see_also': 'see also'}
# 엣지 생성 이력을 적은 note. 관계 설명이 아니므로 문서에 내보내지 않는다.
PROVENANCE = re.compile(
    r'prose[- ]link|prose lineage|progression_drift|linkified|link-prediction|'
    r'common-neighbou?r|materiali[sz]ed|auto-linked|backfill', re.I)


def build(e, byid):
    g = collections.defaultdict(list)
    for r in (e.get('related') or []):
        if r['id'] in byid:
            g[r['kind']].append(r)
    if not g:
        return ''
    here = os.path.dirname(e['file'])
    lines = []

    def link(tid):
        t = byid[tid]
        rel = os.path.relpath(t['file'], here)
        d = (t.get('date') or '').replace('-', '')[2:]
        return f"[{t['title']}]({rel})" + (f" · {d}" if d else '')

    for k in LINEAGE:
        for r in g.pop(k, []):
            n = (r.get('note') or '').strip()
            if n and PROVENANCE.search(n):
                n = ''
            lines.append(f"- **{ABBR[k]}** {link(r['id'])}" + (f" — {n}" if n else ''))
    for k in sorted(g):
        ls = [link(r['id']) for r in g[k]]
        lines.append(f"- **{ABBR.get(k, k)}** " + " · ".join(ls))
    return "## Progression\n" + "\n".join(lines) + "\n"


PROSE_H = re.compile(r'^#{3,4} Progression.*$', re.M)


def extract_prose(text):
    """사람이 쓴 `### Progression` 산문을 떼어낸다.

    1,264개 문서가 research-progression 이 쓴 계보 서사를 갖고 있다. 생성 목록과 별도
    섹션으로 두면 한 문서가 같은 계보를 두 번 말하게 되므로(2026-09-01 실물 확인),
    `## Progression` 한 곳으로 합친다 — 산문이 먼저, 생성 목록이 뒤.
    """
    m = PROSE_H.search(text)
    if not m:
        return text, ''
    nxt = re.search(r'^#{1,4} ', text[m.end():], re.M)
    end = m.end() + (nxt.start() if nxt else len(text) - m.end())
    return text[:m.start()] + text[end:], text[m.end():end].strip()


def splice(text, section):
    """죽은 섹션을 걷어내고, 산문 계보와 생성 목록을 `## Progression` 하나로 합친다."""
    text, prose = extract_prose(text)
    out = []
    for part in re.split(r'(?=^## )', text, flags=re.M):
        h = part.split('\n', 1)[0].strip()
        if h in ('## Related Posts', '## Progression', '## Relevance to QUVI'):
            continue
        out.append(part)
    body = ''.join(out).rstrip() + "\n"
    if not (prose or section):
        return body
    tail = "\n## Progression\n"
    if prose:
        tail += prose + "\n"
    if section:
        tail += ("\n" if prose else "") + section[len("## Progression\n"):]
    return body + tail


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--apply', action='store_true')
    ap.add_argument('--only', default=None)
    ap.add_argument('--sample', type=int, default=0)
    ap.add_argument('--i-know-this-destroys-prose', action='store_true',
                    help='아래 가드를 해제한다. 백업 없이는 쓰지 마라.')
    a = ap.parse_args()

    C = json.load(open('catalog.json'))

    # ⚠ 이 스크립트는 **자기가 만든 결과물에 대해 멱등이 아니다.**
    # 손으로 쓴 계보 산문은 `### Progression` (h3) 에서만 건져 올리는데, 이 스크립트가
    # 한 번 돌고 나면 그 h3 는 사라지고 산문은 `## Progression` (h2) 안으로 들어간다.
    # 두 번째 실행은 h3 를 못 찾아 산문을 0줄 건지고, h2 를 통째로 버린 뒤 catalog 엣지로만
    # 다시 만든다 — 1,264개 문서의 사람 글이 조용히 증발한다.
    # 2026-09-01 리팩터는 이미 적용됐으므로, 지금 재실행은 정확히 그 상태다.
    if not a.i_know_this_destroys_prose:
        import glob
        applied = sum(1 for f in glob.glob('*/*.md')
                      if re.search(r'^## Progression$', open(f, encoding='utf-8').read(), re.M))
        if applied > 100:
            sys.exit(
                f"거부: 이미 {applied}개 문서가 `## Progression` 을 갖고 있다 — 리팩터가 적용된 상태다.\n"
                f"  이 스크립트를 다시 돌리면 손으로 쓴 계보 산문이 사라진다(멱등이 아니다).\n"
                f"  계보를 고치려면 문서가 아니라 그래프를 고쳐라:\n"
                f"    python3 docs/research/scripts/build_catalog.py relate <a> <b> --kind <kind> --note '<이유>'\n"
                f"  정말 재생성해야 한다면 백업을 먼저 뜨고 --i-know-this-destroys-prose 를 붙여라.")
    byid = {x['id']: x for x in C['entries'] if x.get('file')}
    E = [x for x in C['entries'] if not a.only or x.get('category') == a.only]

    before, after, made, changed = [], [], 0, 0
    shown = 0
    for e in E:
        f = e.get('file')
        if not (f and os.path.exists(f)):
            continue
        t = open(f, encoding='utf-8').read()
        sec = build(e, byid)
        n = splice(t, sec)
        before.append(len(t)); after.append(len(n))
        if sec:
            made += 1
        if n != t:
            changed += 1
            if a.apply:
                open(f, 'w', encoding='utf-8').write(n)
        if a.sample and shown < a.sample and sec:
            shown += 1
            print(f"\n{'='*72}\n{f}\n{'='*72}\n{sec}")

    b, af = sorted(before), sorted(after)
    q = lambda s, p: s[int(len(s) * p)]
    print(f"문서 {len(before)}개 · {sum(b)/1e6:.2f}M → {sum(af)/1e6:.2f}M "
          f"({(sum(af)-sum(b))/1e6:+.2f}M)")
    print(f"중앙 {statistics.median(b):.0f} → {statistics.median(af):.0f}자 · "
          f"p90 {q(b,.9)} → {q(af,.9)}")
    print(f"Progression 생성 {made}개 ({100*made/max(len(before),1):.0f}%) · 변경 {changed}개")
    print("APPLIED" if a.apply else "DRY RUN — 쓰지 않음")


if __name__ == '__main__':
    main()
