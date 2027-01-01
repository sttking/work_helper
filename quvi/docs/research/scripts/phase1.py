#!/usr/bin/env python3
"""Phase 1 적용 + 검증을 한 프로세스에서 원자적으로 수행한다.

변환 전 지표를 먼저 재고, 메모리에서 변환한 뒤 사후 지표를 비교한다.
**모든 불변식을 통과할 때만 디스크에 쓴다** — 하나라도 깨지면 아무것도 쓰지 않는다.

불변식
  1. (폐지 2026-09-01) 삭제 섹션의 검증 노트는 구제하지 않기로 했다 — 근거가 함께
     지워져 붕 뜬 주장만 남았기 때문. 헤더로 올라가는 노트만 유지되며 그것은 불변식 7 이
     담당한다. 노트 줄 수는 이제 참고 수치로만 출력한다.
  2. 살아남는 섹션의 문서 상호 링크 손실 0         — progression 그래프 보호
  3. 삭제 섹션에만 있던 링크는 이미 그래프에 존재  — materialize_prose_links.py 선행 필요
  4. Abstract/Summary/Relevance/Related 보유 문서 수 보존
  5. `**Source**` 1줄 + `[original](` 1개, URL 안 공백 0
  6. 삭제 대상 섹션 잔존 0
  7. 제목 이후 프리앰블(섹션 밖 정정 노트) 보존 — 전 코퍼스 8건, 재획득 불가
"""
import json, os, re, sys, argparse, importlib.util, collections
import os as _os
# Paths below are relative to the unit (docs/research/), wherever the script is started from.
_os.chdir(_os.path.dirname(_os.path.dirname(_os.path.abspath(__file__))))

spec = importlib.util.spec_from_file_location(
    "s", os.path.join(os.path.dirname(os.path.abspath(__file__)), "simplify_docs.py"))
S = importlib.util.module_from_spec(spec); spec.loader.exec_module(S)

KEEPERS = ["Abstract", "Summary", "Relevance to QUVI", "Related Posts"]
LINK = re.compile(r'\]\(([^)]*\.md)\)')


def notes(t):
    return sum(1 for l in t.split('\n') if S.NOTE_RE.match(l))


def to_id(f, x):
    p = os.path.normpath(os.path.join(os.path.dirname(f), x))
    return p[:-3] if p.endswith('.md') else p


def run(cat, apply):
    C = json.load(open('catalog.json'))
    byid = {e['id']: e for e in C['entries']}
    E = [e for e in C['entries'] if e.get('category') == cat]
    if not E:
        sys.exit(f"카테고리 '{cat}' 없음")

    # 이미 절삭된 문서에 다시 돌리면 현재의 `**Source**` 라인을 프리앰블로 읽어 두 번
    # 주입한다. Phase 1 이 끝난 코퍼스를 고칠 때는 이 스크립트가 아니라
    # `repair_docs.py`(백업 원본에서 재생성)를 써야 한다.
    already = sum(1 for e in E if e.get('file') and os.path.exists(e['file'])
                  and '**Source**' in open(e['file'], encoding='utf-8').read())
    if already:
        sys.exit(f"'{cat}' 의 {already}개 문서가 이미 절삭된 상태다 — phase1.py 는 멱등이 아니다.\n"
                 f"  도구를 고친 뒤 재적용하려면: python3 docs/research/scripts/repair_docs.py <backup.tar.gz> --apply")

    m = collections.Counter()
    fails, pending = [], []
    for e in E:
        f = e.get('file')
        if not (f and os.path.exists(f)):
            continue
        t = open(f, encoding='utf-8').read()
        n = S.transform(t, e)
        pending.append((f, n))
        m['n'] += 1; m['b_bytes'] += len(t); m['a_bytes'] += len(n)

        # 1
        m['b_notes'] += notes(t); m['a_notes'] += notes(n)
        # 2 — 살아남는 섹션의 링크
        _, secs = S.split_sections(t)
        kept_links = set()
        for h, b in secs:
            if h not in S.DROP:
                kept_links |= {to_id(f, x) for x in LINK.findall(b)}
        after_links = {to_id(f, x) for x in LINK.findall(n)}
        lost_kept = kept_links - after_links
        m['kept_links'] += len(kept_links); m['lost_kept'] += len(lost_kept)
        if lost_kept:
            fails.append(f"[불변식2] {f}: 살아남는 섹션 링크 {len(lost_kept)}개 손실")
        # 3 — 삭제 섹션에만 있던 링크
        rel = {r['id'] for r in (e.get('related') or [])}
        for x in {to_id(f, y) for y in LINK.findall(t)} - after_links:
            if x not in byid:
                m['nonentry'] += 1
            elif x in rel:
                m['in_graph'] += 1
            else:
                m['ungrafted'] += 1
                fails.append(f"[불변식3] {f}: {x} 가 그래프에 없음 — materialize 먼저 돌려라")
        # 4
        for k in KEEPERS:
            if re.search(r'^## ' + re.escape(k) + r'\s*$', t, re.M):
                m['b_' + k] += 1
            if re.search(r'^## ' + re.escape(k) + r'\s*$', n, re.M):
                m['a_' + k] += 1
        # 5
        if n.count('**Source**') != 1 or n.count('[original](') != 1:
            fails.append(f"[불변식5] {f}: Source 라인 이상")
        if re.search(r'\[original\]\([^)]*\s', n):
            fails.append(f"[불변식5] {f}: [original] URL 안에 공백")
        # 7 — 프리앰블
        pre_b = [x.strip() for x in S.split_sections(t)[0].strip().split('\n')[1:] if x.strip()]
        for x in pre_b:
            if x not in n:
                fails.append(f"[불변식7] {f}: 프리앰블 소실 — {x[:70]}")
        m['preamble'] += len(pre_b)
        # 6
        for h, _ in S.split_sections(n)[1]:
            if h in S.DROP:
                fails.append(f"[불변식6] {f}: 삭제 대상 '{h}' 잔존")

    for k in KEEPERS:
        if m['b_' + k] != m['a_' + k]:
            fails.insert(0, f"[불변식4] '{k}' 보유 문서 {m['b_'+k]} → {m['a_'+k]}")

    print(f"=== {cat} ===")
    print(f"문서 {m['n']}개 · {m['b_bytes']/1e6:.2f}M → {m['a_bytes']/1e6:.2f}M "
          f"(−{100*(1-m['a_bytes']/max(m['b_bytes'],1)):.1f}%)")
    print(f"(참고) 검증노트 줄 {m['b_notes']} → {m['a_notes']} — 구제 폐지로 감소가 정상")
    print(f"불변식2 살아남는 섹션 링크 {m['kept_links']} · 손실 {m['lost_kept']}")
    print(f"불변식3 삭제섹션 링크: 그래프에 있음 {m['in_graph']} · 비엔트리 {m['nonentry']} · 미승격 {m['ungrafted']}")
    print(f"불변식7 프리앰블 줄 {m['preamble']}")
    print(f"불변식4 " + " · ".join(f"{k} {m['b_'+k]}→{m['a_'+k]}" for k in KEEPERS))

    if fails:
        print(f"\n❌ FAIL {len(fails)}건 — 아무것도 쓰지 않았다")
        for x in fails[:25]:
            print("  " + x)
        if len(fails) > 25:
            print(f"  … 외 {len(fails)-25}건")
        return 1

    print("\n✅ 불변식 전부 통과")
    if apply:
        for f, n in pending:
            open(f, 'w', encoding='utf-8').write(n)
        print(f"APPLIED — {len(pending)}개 파일")
    else:
        print("DRY RUN — 쓰지 않음")
    return 0


if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('category')
    ap.add_argument('--apply', action='store_true')
    a = ap.parse_args()
    sys.exit(run(a.category, a.apply))
