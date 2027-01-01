#!/usr/bin/env python3
"""이미 절삭된 문서를, 백업 원본에서 다시 읽어 현재 변환기로 재생성한다.

transform() 은 멱등이 아니다(출처 라인이 중복 주입된다). 그래서 도구를 고친 뒤
일부 문서만 고치려면 반드시 **원본에서 다시** 변환해야 한다.

원본은 리팩터 착수 시점의 tar 백업에서 읽는다 — 태그가 아니라 tar 인 이유는
착수 시점에 이미 미커밋 수정이 있던 문서들(ZAS_SQL, agent_evaluation 4건)을
보존하기 위해서다.
"""
import json, os, sys, tarfile, argparse, importlib.util, difflib
import os as _os
# Paths below are relative to the unit (docs/research/), wherever the script is started from.
_os.chdir(_os.path.dirname(_os.path.dirname(_os.path.abspath(__file__))))

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("s", os.path.join(HERE, "simplify_docs.py"))
S = importlib.util.module_from_spec(spec); spec.loader.exec_module(S)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('backup', help='pre-refactor tar.gz 경로')
    ap.add_argument('--apply', action='store_true')
    ap.add_argument('--only', default=None, help='이 카테고리만')
    ap.add_argument('--show', type=int, default=2, help='변경 사례 diff 출력 수')
    a = ap.parse_args()

    E = json.load(open('catalog.json'))['entries']
    if a.only:
        E = [e for e in E if e.get('category') == a.only]
    byfile = {e['file']: e for e in E}

    tf = tarfile.open(a.backup)
    changed, gained, shown = [], 0, 0
    for m in tf.getmembers():
        if not m.isfile():
            continue
        f = m.name[2:] if m.name.startswith('./') else m.name
        e = byfile.get(f)
        if not e or not os.path.exists(f):
            continue
        orig = tf.extractfile(m).read().decode('utf-8')
        new = S.transform(orig, e)
        cur = open(f, encoding='utf-8').read()
        if new == cur:
            continue
        changed.append(f); gained += len(new) - len(cur)
        if shown < a.show:
            shown += 1
            print(f"--- {f}")
            for l in list(difflib.unified_diff(cur.split('\n'), new.split('\n'),
                                               lineterm='', n=1))[2:14]:
                print("   " + l[:150])
        if a.apply:
            open(f, 'w', encoding='utf-8').write(new)

    print(f"\n재생성 대상 {len(changed)}개 · 순증 {gained:+,}자")
    print("APPLIED" if a.apply else "DRY RUN — 쓰지 않음")
    return 0


if __name__ == '__main__':
    sys.exit(main())
