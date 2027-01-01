#!/usr/bin/env python3
"""Phase 1 전처리 — 절삭으로 사라질 산문 링크를 그래프로 승격한다.

삭제 대상 섹션(Differentiation / Key Results / …)에만 존재하는 문서 상호 링크는
절삭과 함께 사라진다. nl2sql 파일럿 기준 624개 중 597개(96%)는 이미
catalog.json 의 related[] 에 있으나 24개는 그래프 밖이었다.

이 스크립트는 그 차집합만 related[] 에 양방향으로 추가한다. 절삭이 그래프를
깎는 대신 늘리게 만드는 것이 목적이다. 2026-09-01 리팩터 Phase 1 에서 1회 실행됐다(엣지 27,170 → 27,324).
"""
import json, os, re, sys, argparse, importlib.util, collections
import os as _os
# Paths below are relative to the unit (docs/research/), wherever the script is started from.
_os.chdir(_os.path.dirname(_os.path.dirname(_os.path.abspath(__file__))))

spec = importlib.util.spec_from_file_location("s", os.path.join(os.path.dirname(__file__), "simplify_docs.py"))
S = importlib.util.module_from_spec(spec); spec.loader.exec_module(S)

NOTE = "prose-link materialized (phase1 절삭 전 구제)"


def to_id(src_file, target):
    p = os.path.normpath(os.path.join(os.path.dirname(src_file), target))
    return p[:-3] if p.endswith('.md') else p


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--apply', action='store_true')
    ap.add_argument('--only', default=None)
    a = ap.parse_args()

    cat = json.load(open('catalog.json'))
    E = cat['entries']
    byid = {e['id']: e for e in E}
    scope = [e for e in E if not a.only or e.get('category') == a.only]
    if a.only and not scope:
        sys.exit(f"카테고리 '{a.only}' 없음")

    add, dangling, stat = [], [], collections.Counter()
    for e in scope:
        f = e.get('file')
        if not (f and os.path.exists(f)):
            continue
        t = open(f, encoding='utf-8').read()
        n = S.transform(t, e)
        cur = {re.sub(r'\.md$', '', x) for x in re.findall(r'\]\(([^)]*\.md)\)', n)}
        lost = {to_id(f, x) for x in re.findall(r'\]\(([^)]*\.md)\)', t)} - {to_id(f, x) for x in re.findall(r'\]\(([^)]*\.md)\)', n)}
        rel = {r['id'] for r in (e.get('related') or [])}
        for x in lost:
            if x not in byid:
                dangling.append((e['id'], x)); stat['오링크'] += 1
            elif x in rel:
                stat['이미 있음'] += 1
            else:
                add.append((e['id'], x)); stat['승격'] += 1

    print(f"범위: {a.only or '전체'} ({len(scope)}개 문서)")
    print(dict(stat))
    for src, dst in add:
        print(f"  + {src.split('/')[-1][:46]} ↔ {dst.split('/')[-1][:46]}")
    if dangling:
        print(f"\n오링크(대상 문서 없음) {len(dangling)}건 — 승격하지 않음:")
        for src, dst in dangling:
            print(f"  ! {src} → {dst}")

    if a.apply and add:
        for src, dst in add:
            for x, y in ((src, dst), (dst, src)):
                e = byid[x]
                e.setdefault('related', [])
                if not any(r['id'] == y for r in e['related']):
                    e['related'].append({"id": y, "kind": "see_also", "note": NOTE})
        json.dump(cat, open('catalog.json', 'w', encoding='utf-8'),
                  ensure_ascii=False, indent=2)
        print(f"\nAPPLIED — {len(add)}쌍 양방향 추가, catalog.json 갱신")
    else:
        print("\nDRY RUN — 쓰지 않음")


if __name__ == '__main__':
    main()
