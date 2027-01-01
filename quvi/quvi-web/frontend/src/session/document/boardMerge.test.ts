// Purpose: invariant — what a person drew and what the agent changed meanwhile are both on the merged whiteboard, or the person is told how many
// shapes both of them changed; a file's own keys outlive a save.
// Rule: CNM-I29
import { expect, test } from 'vitest';
import { boardChanged, boardText, mergeBoards, parseBoard, type Board, type Shape } from './boardMerge';

const box = (id: string, more: Partial<Shape> = {}): Shape => ({ id, type: 'rectangle', x: 0, y: 0, width: 100, height: 50, strokeColor: '#000', boundElements: null, version: 1, ...more });
const board = (elements: Shape[], more: Partial<Board> = {}): Board => ({ elements, appState: { viewBackgroundColor: '#fff' }, files: {}, ...more });
const byId = (b: Board) => Object.fromEntries(b.elements.map((e) => [e.id, e]));

test('changes to different shapes, and to different sides of one shape, are both kept', () => {
  const base = board([box('a'), box('b'), box('c')]);
  const mine = board([box('a', { x: 40 }), box('b'), box('mine')], { appState: { viewBackgroundColor: '#eee' } });
  const theirs = board([box('a', { strokeColor: 'red', version: 9 }), box('b', { width: 300 }), box('c'), box('theirs')]);

  const { board: merged, conflicts } = mergeBoards(base, mine, theirs);

  expect(conflicts).toBe(0);
  expect(byId(merged)).toMatchObject({ a: { x: 40, strokeColor: 'red', version: 10 }, b: { width: 300 }, mine: {}, theirs: {} });
  expect(merged.elements.map((e) => e.id).sort()).toEqual(['a', 'b', 'mine', 'theirs']);
  expect(merged.appState.viewBackgroundColor).toBe('#eee');
});

test('where both changed the same thing the person\'s stands and is counted, and a shape one deleted and the other changed stays', () => {
  const base = board([box('a'), box('b'), box('c')]);
  const mine = board([box('a', { x: 10 }), box('c', { x: 5 })]);
  const theirs = board([box('a', { x: 99 }), box('b', { strokeColor: 'red' })]);

  const { board: merged, conflicts } = mergeBoards(base, mine, theirs);

  expect(conflicts).toBe(3);
  expect(byId(merged)).toMatchObject({ a: { x: 10 }, b: { strokeColor: 'red' }, c: { x: 5 } });
});

test('an arrow reaches both shapes after one side moved each', () => {
  const arrow = (more: Partial<Shape>) => ({ id: 'ab', type: 'arrow', x: 100, y: 25, width: 100, height: 0, points: [[0, 0], [100, 0]],
    startBinding: { elementId: 'a' }, endBinding: { elementId: 'b' }, version: 1, ...more });
  const base = board([box('a'), box('b', { x: 200 }), arrow({})]);
  // The person moved a down by 30, the agent moved b right by 50, and each one's arrow followed its own shape only.
  const mine = board([box('a', { y: 30 }), box('b', { x: 200 }), arrow({ y: 55, points: [[0, 0], [100, -30]], height: 30 })]);
  const theirs = board([box('a'), box('b', { x: 250 }), arrow({ points: [[0, 0], [150, 0]], width: 150 })]);

  expect(byId(mergeBoards(base, mine, theirs).board).ab).toMatchObject({ x: 100, y: 55, points: [[0, 0], [150, -30]], width: 150, height: 30 });
});

test('labels and arrows both sides attached to one shape stay attached, in the order each put them', () => {
  const base = board([box('a', { boundElements: [{ id: 'gone', type: 'arrow' }] }), box('b')]);
  const mine = board([box('a', { boundElements: [{ id: 'gone', type: 'arrow' }, { id: 'm', type: 'arrow' }] }), box('m'), box('b')]);
  const theirs = board([box('b'), box('a', { boundElements: [{ id: 't', type: 'text' }] }), box('t')]);

  const { board: merged } = mergeBoards(base, mine, theirs);

  expect(byId(merged).a.boundElements).toEqual([{ id: 'm', type: 'arrow' }, { id: 't', type: 'text' }]);
  expect(merged.elements.map((e) => e.id)).toEqual(['b', 'a', 'm', 't']);
});

test('only what a person sees counts as a change', () => {
  const was = board([box('a'), box('b')]);
  expect(boardChanged(was, board([box('a', { version: 7, index: 'a1', boundElements: undefined }), box('b')]))).toBe(false);
  expect(boardChanged(was, board([box('b'), box('a')]))).toBe(true);
  expect(boardChanged(was, board([box('a', { x: 1 }), box('b')]))).toBe(true);
});

test('a saved file keeps the keys it came with, and what is no whiteboard is said so', () => {
  const read = parseBoard('{"type":"excalidraw","source":"made up","ours":1,"elements":[{"id":"a"},{"id":"x","isDeleted":true}]}')!;
  expect(JSON.parse(boardText(read.top, board([box('b')])))).toMatchObject({ type: 'excalidraw', source: 'made up', ours: 1, elements: [{ id: 'b' }] });
  expect(read.elements.map((e) => e.id)).toEqual(['a']);
  expect(['', '[]', '{"elements":{}}', 'x'].map(parseBoard)).toEqual([null, null, null, null]);
});
