#!/usr/bin/env python3
"""문서 계약 검사 — 2026-09-01 리팩터가 세운 문서 계약을 상시 검증한다.

계약(shared-reference.md `### Document Shape`): 문서는 헤더 2줄 + `## Abstract`(paper) 또는
`## Summary`(blog) + `## Progression`. 그 외 섹션 없음.

**글자 수 상한은 검사하지 않는다.** 계획서 초안의 "≤2,500자"는 폐기됐다 — 실측 2,835/4,005
가 넘는데 넘게 만드는 것은 `## Progression` 길이이고 그건 이 리팩터가 지키기로 한 자산이다.
이웃이 20개인 허브 문서를 자르는 규칙은 정확히 잘못된 것을 자른다.

  python3 docs/research/scripts/check_doc_budget.py          # 전체
  python3 docs/research/scripts/check_doc_budget.py nl2sql   # 카테고리 한정
"""
import json
import os
import re
import sys
import glob
import os as _os
# Paths below are relative to the unit (docs/research/), wherever the script is started from.
_os.chdir(_os.path.dirname(_os.path.dirname(_os.path.abspath(__file__))))

CATS = ("nl2sql dba_agent agent_engineering agent_evaluation zero_trust context_memory "
        "model_training ontology foundations").split()
ALLOWED = {"Abstract", "Summary", "Progression"}
# 2026-09-01 에 4,005개 문서에서 걷어낸 섹션. 하나라도 되살아나면 코퍼스가 두 형태로 갈린다.
BANNED = ("Overview|Key Insights|Key Results|Methodology|Differentiation|Limitations|"
          "Architecture|Practical Takeaways|Related Posts|Relevance to QUVI|Significance|"
          "Implications|Experiments|Key Findings|Main Idea|Key Contributions")
BANNED_RX = re.compile(rf'^#{{2,4}} *({BANNED})', re.M)


def _ymd(eid):
    """파일명 앞 6자리 → (YYYY, MM, DD). 2자리 연도라 50 이상은 19xx (LSTM 971115 = 1997)."""
    m = re.match(r'^(\d{2})(\d{2})(\d{2})', eid.split('/')[-1])
    if not m:
        return None
    yy = int(m.group(1))
    return (1900 + yy if yy >= 50 else 2000 + yy, m.group(2), m.group(3))


def slug(h):
    h = re.sub(r'`', '', h)
    h = re.sub(r'\[([^\]]*)\]\([^)]*\)', r'\1', h)
    return re.sub(r'\s', '-', re.sub(r'[^\w\s-]', '', h.lower()))


def anchors(path):
    out = set()
    for line in open(path, encoding='utf-8'):
        m = re.match(r'^(#{1,6})\s+(.*)$', line.rstrip())
        if m:
            out.add(slug(m.group(2)))
    return out


def main():
    only = sys.argv[1] if len(sys.argv) > 1 else None
    cats = [only] if only else CATS
    docs = [f for c in cats for f in sorted(glob.glob(c + '/*.md'))
            if not f.endswith('AGENTS.md')]
    if not docs:
        sys.exit(f"문서를 못 찾았다: {only or 'all'}")

    bad = []
    anchor_cache = {}
    for f in docs:
        t = open(f, encoding='utf-8').read()
        heads = re.findall(r'^## (.+)$', t, re.M)

        for h in heads:
            if h not in ALLOWED:
                bad.append((f, f"섹션 '{h}' — 계약은 {sorted(ALLOWED)} 뿐"))
        if BANNED_RX.search(t):
            bad.append((f, f"삭제된 섹션 부활: {BANNED_RX.search(t).group(0).strip()}"))
        if heads.count('Progression') > 1:
            bad.append((f, "`## Progression` 이 2개 이상"))
        if 'Abstract' not in heads and 'Summary' not in heads:
            bad.append((f, "`## Abstract` 도 `## Summary` 도 없다"))

        head = t.split('\n## ')[0]
        if head.count('**Source**') != 1:
            bad.append((f, f"헤더 `**Source**` 가 {head.count('**Source**')}개"))
        if head.count('**Difficulty**') != 1:
            bad.append((f, f"헤더 `**Difficulty**` 가 {head.count('**Difficulty**')}개"))
        if '[original](' not in head:
            bad.append((f, "헤더에 `[original](...)` 링크가 없다"))

        d = os.path.dirname(f)
        for m in re.finditer(r'\]\(((?!https?:|#)[^)\s]+\.md)(#([^)\s]+))?\)', t):
            tgt = os.path.normpath(os.path.join(d, m.group(1)))
            if not os.path.exists(tgt):
                bad.append((f, f"깨진 링크: {m.group(1)}"))
            elif m.group(3):
                if tgt not in anchor_cache:
                    anchor_cache[tgt] = anchors(tgt)
                if m.group(3) not in anchor_cache[tgt]:
                    bad.append((f, f"깨진 앵커: {m.group(1)}#{m.group(3)}"))

    # 카탈로그 검사
    if not only and os.path.exists('catalog.json'):
        E = json.load(open('catalog.json', encoding='utf-8'))['entries']
        for k in ('relevance_mode', 'relevance_status'):
            n = sum(1 for e in E if k in e)
            if n:
                bad.append(('catalog.json', f"제거한 필드 `{k}` 가 {n}개 엔트리에 부활"))

        # 계보 방향. `relate A B --kind predecessor` 는 "B 가 A 의 선행"이라는 뜻인데
        # 반대로 읽고 쓰기 쉬워서, 2026-09-01 전수 검사에서 7,318개 중 385쌍이 뒤집혀
        # 있었다. note 는 전부 올바른 방향으로 쓰여 있었으므로 사람의 오해가 아니라
        # 플래그의 모호함이 원인이다. 정당한 역전(개정판 날짜·동시 연구·개념 계보)이
        # 있으므로 **위반이 아니라 경고**로 센다.
        byid = {e['id']: e for e in E}
        inv = 0
        for e in E:
            a = _ymd(e['id'])
            if not a:
                continue
            for r in (e.get('related') or []):
                k = r.get('kind')
                if k not in ('predecessor', 'successor'):
                    continue
                t2 = byid.get(r.get('id'))
                b = _ymd(t2['id']) if t2 else None
                if not b or a == b:
                    continue
                if (k == 'predecessor' and b > a) or (k == 'successor' and b < a):
                    inv += 1
        if inv:
            print(f"⚠ 계보 방향이 날짜와 어긋나는 엣지 {inv}개 "
                  f"({inv // 2}쌍). 위반으로 세지는 않는다 — 개정판 날짜·동시 연구·"
                  f"발표 순서와 다른 개념 계보는 정당하다. 늘어나면 살펴봐라.")

    for f, why in bad:
        print(f"{f}: {why}")
    print(f"\n문서 {len(docs)}개 · 위반 {len(bad)}건")
    sys.exit(1 if bad else 0)


if __name__ == '__main__':
    main()
