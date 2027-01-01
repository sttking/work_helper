// Purpose: invariant — what a person is shown as changed between two versions of a file: a moved row, column or line break is
// not a change, and work stays bounded whatever the two files hold.
// Rule: CNM-I28
import { expect, test } from 'vitest';
import type { Sheet } from './document';
import { hunksOf, lastEarlier, linesOf, pageMarks, sheetChanges } from './changes';

const sheet = (...rows: string[][]): Sheet => ({ name: 's', rows: rows.map((r, i) => ({ n: i + 1, cells: r.map((text, at) => ({ at, text })) })) });

test('the last earlier version of a file is the highest number in its own folder', () => {
  const files = ['outputs/a.docx', 'outputs/earlier versions/a (2).docx', 'outputs/earlier versions/a (10).docx',
    'outputs/earlier versions/a (2) (11).docx', 'outputs/earlier versions/a (12).pdf', 'outputs/x/earlier versions/y/a (1).docx',
  ].map((name) => ({ name }));
  expect(lastEarlier('outputs/a.docx', files)).toBe('outputs/earlier versions/a (10).docx');
  expect(lastEarlier('outputs/a (2).docx', files)).toBe('outputs/earlier versions/a (2) (11).docx');
  expect(lastEarlier('outputs/x/y/a.docx', files)).toBe('outputs/x/earlier versions/y/a (1).docx');
  expect(lastEarlier('outputs/b.docx', files)).toBeNull();
  expect(lastEarlier('outputs/earlier versions/a (2).docx', files)).toBeNull();
  expect(lastEarlier('a.docx', files)).toBeNull();
});

test('the hunks turn one list into the other, on random lists too', () => {
  let seed = 7;
  const next = (n: number) => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed % n; };
  for (let round = 0; round < 300; round++) {
    const a = Array.from({ length: next(12) }, () => 'abcd'[next(4)]);
    const b = Array.from({ length: next(12) }, () => 'abcd'[next(4)]);
    const made: string[] = [];
    let at = 0;
    for (const h of hunksOf(a, b)) {
      made.push(...a.slice(at, h.a0), ...b.slice(h.b0, h.b1));
      expect(h.a1 - h.a0 + h.b1 - h.b0).toBeGreaterThan(0);
      at = h.a1;
    }
    expect([...made, ...a.slice(at)]).toEqual(b);
  }
});

test('two long files with nothing in common are one change, soon', () => {
  const a = Array.from({ length: 50_000 }, (_, i) => `a${i}`);
  const b = Array.from({ length: 50_000 }, (_, i) => `b${i}`);
  const from = performance.now();
  expect(hunksOf(a, b)).toEqual([{ a0: 0, a1: 50_000, b0: 0, b1: 50_000 }]);
  expect(performance.now() - from).toBeLessThan(3000);
});

test('text keeps the removed line where it stood', () => {
  const { lines, count } = linesOf({ text: '하나\n둘\n셋\n' }, { text: '하나\n이\n셋\n넷' });
  expect(count).toBe(2);
  expect(lines).toEqual([{ text: '하나', kind: 'same' }, { text: '둘', kind: 'removed', change: 0 }, { text: '이', kind: 'added' },
    { text: '셋', kind: 'same' }, { text: '넷', kind: 'added', change: 1 }]);
});

test('on pages a word broken at another place is no change, a new one is marked and a removed one marks what follows', () => {
  const { marks, count, pageOf } = pageMarks([['매출은 120억', '원이다', '비용은 80억'], ['끝 줄']],
    [['매출은 150', '억원이다'], ['비용은 80억', '줄']]);
  expect(count).toBe(2);
  expect(pageOf).toEqual([1, 2]);
  expect(marks.get(1)!.map((m) => m.was)).toEqual(['120억 원이다', '120억 원이다']);
  expect(marks.get(2)).toEqual([{ item: 1, from: 0, to: 1, change: 1, was: '끝', gone: true }]);
  expect(pageMarks([['프로젝트를 마쳤다']], [['프로', '젝트를 마쳤다']]).count).toBe(0);
});

test('a row or a column put in moves the rest without marking it', () => {
  const before = sheet(['지역', '1월', '2월'], ['서울', '10', '20'], ['부산', '30', '40'], ['대구', '50', '60']);
  const row = sheetChanges(before, sheet(['지역', '1월', '2월'], ['서울', '10', '20'], ['인천', '7', '8'], ['부산', '30', '41'], ['대구', '50', '60']));
  expect([...row.cells]).toEqual([['3:0', null], ['3:1', null], ['3:2', null], ['4:2', '40']]);
  const column = sheetChanges(before, sheet(['지역', '1월', '신규', '2월'], ['서울', '10', '1', '20'], ['부산', '30', '2', '40'], ['대구', '50', '3', '60']));
  expect([...column.cells.keys()]).toEqual(['1:2', '2:2', '3:2', '4:2']);
  const gone = sheetChanges(before, sheet(['지역', '2월'], ['서울', '20'], ['대구', '60']));
  expect(gone.cells.size).toBe(0);
  expect(gone.removedRows).toEqual(['부산 · 30 · 40']);
  expect(gone.removedColumns).toBe(1);
});

test('a column or a row whose values all changed is changed, not removed and put in', () => {
  const before = sheet(['지역', '합계', '비고'], ['서울', '10', '가'], ['부산', '20', '나']);
  const totals = sheetChanges(before, sheet(['지역', '합계', '비고'], ['서울', '11', '가'], ['부산', '22', '나']));
  expect([[...totals.cells], totals.removedColumns]).toEqual([[['2:1', '10'], ['3:1', '20']], 0]);
  const unnamed = sheetChanges(sheet(['서울', '10', 'x'], ['부산', '20', 'y']), sheet(['서울', '11', 'x'], ['부산', '22', 'y']));
  expect([[...unnamed.cells.values()], unnamed.removedColumns]).toEqual([['10', '20'], 0]);
  const row = sheetChanges(before, sheet(['지역', '합계', '비고'], ['서울', '99', '다'], ['부산', '20', '나']));
  expect([[...row.cells], row.removedRows]).toEqual([[['2:1', '10'], ['2:2', '가']], []]);
});

test('a cell emptied or filled is a change, and a sheet that was not there is new', () => {
  const changed = sheetChanges(sheet(['a', 'b'], ['c', 'd']), sheet(['a', 'b'], ['c', '']));
  expect([...changed.cells]).toEqual([['2:1', 'd']]);
  expect(sheetChanges(undefined, sheet(['a'])).isNew).toBe(true);
  expect(sheetChanges(sheet(['a']), sheet(['b'])).cells.get('1:0')).toBe('a');
});

test('what a cut file pushes past its end or pulls in from there is neither removed nor put in', () => {
  const all = Array.from({ length: 1005 }, (_, i) => [`이름${i}`, `${i}`, `값${i}`]);
  const cut = (rows: string[][]): Sheet => ({ ...sheet(...rows.slice(0, 1000)), more: rows.length > 1000 });
  const said = (before: string[][], after: string[][]) => {
    const { cells, removedRows, removedColumns } = sheetChanges(cut(before), cut(after));
    return [[...cells.keys()], removedRows, removedColumns];
  };
  const put = [...all.slice(0, 5), ['새', '것', '임'], ...all.slice(5)];
  expect(said(all, put)).toEqual([['6:0', '6:1', '6:2'], [], 0]);
  expect(said(put, all)).toEqual([[], ['새 · 것 · 임'], 0]);
  // 앞 판은 다 보였고 지금 판만 잘렸다.
  expect(said(all.slice(0, 1000), put.slice(0, 1001))).toEqual([['6:0', '6:1', '6:2'], [], 0]);
  // 다 보인 끝에서 지운 행은 지운 행이다.
  expect(said(all.slice(0, 9), all.slice(0, 7))).toEqual([[], ['이름7 · 7 · 값7', '이름8 · 8 · 값8'], 0]);
  // 잘린 시트에서도 지운 열은 지운 열이다.
  expect(said(all, all.map((r) => r.slice(0, 2)))).toEqual([[], [], 1]);

  const wide = (from: number, more: string[] = []): Sheet => ({ ...sheet(...['가', '나', '다'].map((r) =>
    [...more.map((m) => m + r), ...Array.from({ length: 105 }, (_, c) => `${r}${c}`).slice(from)].slice(0, 100))), more: true });
  const wider = sheetChanges(wide(0), wide(0, ['새']));
  expect([[...wider.cells.keys()], wider.removedColumns]).toEqual([['1:0', '2:0', '3:0'], 0]);
  const narrower = sheetChanges(wide(0), wide(1));
  expect([narrower.cells.size, narrower.removedColumns]).toEqual([0, 1]);
});

test('a cut text says only the lines that were put in or taken out', () => {
  const all = Array.from({ length: 200 }, (_, i) => `줄 ${i} ${'가'.repeat(i % 7)}`);
  const cut = (lines: string[]) => {
    const text = lines.join('\n').slice(0, 900);
    return { text: text.slice(0, text.lastIndexOf('\n') + 1), cut: true };
  };
  const said = (before: { text: string; cut?: boolean }, after: { text: string; cut?: boolean }) =>
    linesOf(before, after).lines.filter((l) => l.kind !== 'same').map((l) => `${l.kind} ${l.text}`);
  const put = [...all.slice(0, 3), '새 줄이 하나 들어왔다', ...all.slice(3)];
  expect(said(cut(all), cut(put))).toEqual(['added 새 줄이 하나 들어왔다']);
  expect(said(cut(put), cut(all))).toEqual(['removed 새 줄이 하나 들어왔다']);
  expect(linesOf(cut(all), cut(all.map((l) => `x${l}`))).count).toBe(1);
});
