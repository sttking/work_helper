// Purpose: regression — a save refused because the agent changed the file meanwhile reads it again and writes both changes; the first try at this
// wrote the drawing from before the merge over what the agent had just written, and nothing said so. Work not saved outlives the closed panel.
// Rule: CNM-I29
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { ApiError } from '../api';
import type { Board, Shape } from './boardMerge';
import Whiteboard, { type BoardEdit, type BoardRead } from './Whiteboard';

const appState = { isLoading: false, cursorButton: 'up', editingTextElement: null, newElement: null, multiElement: null, editingLinearElement: null,
  viewBackgroundColor: '#fff', gridSize: 20, gridStep: 5, gridModeEnabled: false, scrollX: 0, scrollY: 0, zoom: { value: 1 } };
let draw: (elements: Shape[]) => void;
let scene: Shape[];

// The library as far as this screen leans on it: its own state, with onChange told later than the scene changes. It tells from
// componentDidUpdate, so nothing any more once it is gone.
vi.mock('@excalidraw/excalidraw', async () => {
  const { useEffect } = await import('react');
  const Nothing = () => null;
  const MainMenu = Object.assign(Nothing, { Separator: Nothing, DefaultItems: new Proxy({}, { get: () => Nothing }) });
  function Excalidraw(props: { initialData: Board; onChange: (e: Shape[], s: unknown, f: unknown) => void; excalidrawAPI: (api: unknown) => void }) {
    useEffect(() => {
      scene = props.initialData.elements;
      let later: ReturnType<typeof setTimeout> | undefined;
      const tell = () => props.onChange(scene, appState, {});
      props.excalidrawAPI({
        scrollToContent: () => undefined, addFiles: () => undefined, getFiles: () => ({}), getAppState: () => appState, getSceneElementsIncludingDeleted: () => scene,
        updateScene: ({ elements }: { elements: Shape[] }) => { scene = elements; clearTimeout(later); later = setTimeout(tell, 50); },
      });
      draw = (elements) => { scene = elements; tell(); };
      tell();
      return () => clearTimeout(later);
    }, []);
    return null;
  }
  return {
    Excalidraw, MainMenu, CaptureUpdateAction: { NEVER: 'NEVER' },
    restore: (board: Board) => ({ ...board, appState: { ...appState, ...board.appState } }),
    serializeAsJSON: (elements: Shape[], state: object, files: object) => JSON.stringify({ elements, appState: state, files }),
  };
});
vi.mock('@excalidraw/excalidraw/index.css', () => ({}));

const box = (id: string, more: Partial<Shape> = {}): Shape => ({ id, type: 'rectangle', x: 0, strokeColor: '#000', ...more });
const read = (version: string, elements: Shape[]): BoardRead => ({ version, text: JSON.stringify({ type: 'excalidraw', elements, appState: {} }) });
const written = (text: string) => (JSON.parse(text) as Board).elements;
afterEach(cleanup);

test('what the agent wrote before a save is in the saved file with what the person drew', async () => {
  const saves: [Shape[], string][] = [];
  const edit: BoardEdit = {
    key: 's/both',
    save: async (text, version) => {
      saves.push([written(text), version]);
      if (version === 'v1') throw new ApiError(409, 'changed', 'file.changed');
      return { version: 'v3', movedTo: null };
    },
    read: async () => read('v2', [box('a', { strokeColor: 'red' }), box('theirs')]),
  };
  render(<Whiteboard title="b.excalidraw" read={read('v1', [box('a')])} edit={edit} />);
  act(() => draw([box('a', { x: 5 }), box('mine')]));
  await waitFor(() => expect(screen.getByTestId('whiteboard-save')).toHaveProperty('disabled', false));

  fireEvent.click(screen.getByTestId('whiteboard-save'));

  await waitFor(() => expect(screen.getByTestId('whiteboard-state').textContent).toBe('Saved'));
  expect(saves.map(([, version]) => version)).toEqual(['v1', 'v2']);
  expect(saves[1][0].map((e) => e.id).sort()).toEqual(['a', 'mine', 'theirs']);
  expect(saves[1][0].find((e) => e.id === 'a')).toMatchObject({ x: 5, strokeColor: 'red' });
});

test('what was not saved stands again when the file is opened again, over what the agent changed meanwhile', async () => {
  const edit: BoardEdit = { key: 's/kept', save: vi.fn(), read: vi.fn() };
  const { unmount } = render(<Whiteboard title="b.excalidraw" read={read('v1', [box('a')])} edit={edit} />);
  act(() => draw([box('a'), box('mine')]));
  unmount();
  const leaving = new Event('beforeunload', { cancelable: true });
  window.dispatchEvent(leaving);
  expect(leaving.defaultPrevented).toBe(true);

  render(<Whiteboard title="b.excalidraw" read={read('v2', [box('a', { strokeColor: 'red' })])} edit={edit} />);

  await waitFor(() => expect(scene.map((e) => [e.id, e.strokeColor])).toEqual([['a', 'red'], ['mine', '#000']]));
  expect(screen.getByTestId('whiteboard-save')).toHaveProperty('disabled', false);
});

test('what was drawn while the first save of an attachment was on its way stands unsaved in the new file, not in the attachment', async () => {
  let arrive = () => undefined as void;
  const open = vi.fn();
  const edit: BoardEdit = {
    key: 's/attached',
    save: () => new Promise((saved) => { arrive = () => saved({ version: 'v2', movedTo: { key: 's/new', open } }); }),
    read: vi.fn(),
  };
  const attached = render(<Whiteboard title="b.excalidraw" read={read('v1', [box('a')])} edit={edit} />);
  act(() => draw([box('a'), box('saved')]));
  await waitFor(() => expect(screen.getByTestId('whiteboard-save')).toHaveProperty('disabled', false));
  fireEvent.click(screen.getByTestId('whiteboard-save'));
  act(() => draw([box('a'), box('saved'), box('late')]));
  act(() => arrive());
  await waitFor(() => expect(open).toHaveBeenCalled());
  act(() => draw([box('a'), box('saved'), box('late'), box('later')]));
  attached.unmount();

  const made = render(<Whiteboard title="b.excalidraw" read={read('v2', [box('a'), box('saved')])} edit={{ ...edit, key: 's/new' }} />);
  expect(scene.map((e) => e.id)).toEqual(['a', 'saved', 'late', 'later']);
  expect(screen.getByTestId('whiteboard-save')).toHaveProperty('disabled', false);
  made.unmount();

  render(<Whiteboard title="b.excalidraw" read={read('v1', [box('a')])} edit={edit} />);
  expect(scene.map((e) => e.id)).toEqual(['a']);
});
