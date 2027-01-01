// Ported from web_quvi attachment-paste-keeps-copied-text.test.mjs, plus the per-message gate of
// attachment-manager.js.
// incident — a text cell copied from Excel and pasted into the input became a picture attachment instead of text (the picture
// the clipboard carries beside the text won). Text with HTML that holds no picture pastes as text; a screenshot, a web "copy
// image" and a copied file attach. A copy with both text and HTML that holds a picture (an Excel cell with a picture, a webpage
// selection with an inline image) pastes its text too and attaches the picture only when the model takes images — unlike
// web_quvi, whose paste there attaches the picture alone and drops the text.
// invariant — a file dropped anywhere on the conversation screen attaches as one dropped on the input does, and is left to the place
// that takes it itself, to nobody on the rail, and never to the browser.
// Rule: CW-I27
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { createRef, type DragEvent } from 'react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { refuseStrayFiles } from '../../shell/strayFiles';
import { FRAME_FILE_DRAG } from './frameFileDrag';
import { QuestionInput } from './QuestionInput';
import { admit, admitToRoom, formatLimit, pastedFiles } from './attachments';

const MAX_FILES = 20;
const MAX_FILE_BYTES = 5 * 1024 * 1024;
const MAX_TOTAL_BYTES = 20 * 1024 * 1024;
const SET = { maxFiles: MAX_FILES, maxFileBytes: MAX_FILE_BYTES, maxTotalBytes: MAX_TOTAL_BYTES };

const png = { kind: 'file', type: 'image/png', getAsFile: () => new File(['x'], 'image.png', { type: 'image/png' }) };
const clip = (items: object[], data: Record<string, string>) =>
  ({ items, getData: (type: string) => data[type] ?? '' }) as unknown as DataTransfer;

test('an Excel text cell copy (text, table HTML and a picture) pastes as text, nothing attached', () => {
  expect(pastedFiles(clip([png], { 'text/plain': 'sales\t100', 'text/html': '<table><tr><td>sales</td><td>100</td></tr></table>' }))).toEqual([]);
});

test('an Excel cell holding a picture (text and HTML with a picture) attaches the picture', () => {
  expect(pastedFiles(clip([png], { 'text/plain': 'logo\t100', 'text/html': '<table><tr><td><img src="file:///tmp/image001.png"></td></tr></table>' }))).toHaveLength(1);
});

test('a screenshot (a picture only) attaches', () => {
  expect(pastedFiles(clip([png], {}))).toHaveLength(1);
});

test('a web "copy image" (HTML and a picture, no text) attaches', () => {
  expect(pastedFiles(clip([png], { 'text/html': '<img src="https://example.com/a.png">' }))).toHaveLength(1);
});

test('a paste with no file is left alone', () => {
  expect(pastedFiles(clip([{ kind: 'string', type: 'text/plain' }], { 'text/plain': 'abc' }))).toEqual([]);
});

test('where the deployment sets them: at most so many attachments to a conversation, the chips held included, and a file past its limit is refused by name', () => {
  const small = (n: string) => new File(['x'], n);
  const big = new File(['x'], 'huge.csv');
  Object.defineProperty(big, 'size', { value: MAX_FILE_BYTES + 1 });
  const held = Array.from({ length: MAX_FILES - 2 }, (_, i) => ({ name: `h${i}.csv`, size: 1 }));
  const { accepted, refused, noRoom } = admit([small('a.csv'), big, small('b.csv'), small('c.csv')], held, false, SET);
  expect(accepted.map((f) => f.name)).toEqual(['a.csv', 'b.csv']);
  expect(refused).toEqual([
    `The file is too large (max ${formatLimit(MAX_FILE_BYTES)}): huge.csv`,
    `You can attach up to ${MAX_FILES} files per conversation. Take a file out in the attachment list and try again.`,
  ]);
  expect(noRoom).toEqual([refused[1]]);
});

test('the limits are the ones the server said: a phone video goes in beside a full document budget, and a limit left out does not exist', () => {
  const sized = (n: string, size: number) => {
    const f = new File(['x'], n);
    Object.defineProperty(f, 'size', { value: size });
    return f;
  };
  const MB = 1024 * 1024;
  const said = { maxFiles: 3, maxFileBytes: 2 * MB, maxTotalBytes: 3 * MB, maxMediaBytes: 100 * MB };
  const full = [{ name: 'a.csv', size: 3 * MB }];
  expect(admit([sized('clip.MOV', 100 * MB)], full, false, said).refused).toEqual([]);
  expect(admit([sized('clip.mov', 100 * MB + 1)], [], false, said).refused).toEqual(['The file is too large (max 100MB): clip.mov']);
  expect(admit([sized('b.csv', 3 * MB)], [], false, said).refused).toEqual(['The file is too large (max 2MB): b.csv']);
  expect(admit([sized('b.csv', 2 * MB)], [{ name: 'clip.mov', size: 90 * MB }], false, said).refused).toEqual([]);
  expect(admit([sized('b.csv', 900 * MB)], full, false, {}).refused).toEqual([]);
});

// Ported from web_quvi chat-attachment-total-limit.test.mjs (Rule: CW-I21).
test('text files together stop at the total, the chips sent on earlier turns included, and images draw nothing on that total', () => {
  const csv = (n: string, size: number) => {
    const f = new File(['x'], n, { type: 'text/csv' });
    Object.defineProperty(f, 'size', { value: size });
    return f;
  };
  const full = Math.floor(MAX_TOTAL_BYTES / MAX_FILE_BYTES);
  const files = Array.from({ length: full }, (_, i) => csv(`t${i}.csv`, MAX_FILE_BYTES));
  const over = `The attachments exceed the total size limit (max ${formatLimit(MAX_TOTAL_BYTES)}): c.csv`;
  expect(admit([...files, csv('c.csv', MAX_TOTAL_BYTES - full * MAX_FILE_BYTES + 1)], [], false, SET).refused).toEqual([over]);
  const sent = files.map((f) => ({ name: f.name, size: f.size }));
  expect(admit([csv('c.csv', MAX_TOTAL_BYTES - full * MAX_FILE_BYTES + 1)], sent, false, SET).refused).toEqual([over]);
  const shot = new File(['x'], 'shot.png', { type: 'image/png' });
  Object.defineProperty(shot, 'size', { value: MAX_FILE_BYTES });
  expect(admit([shot], sent, true, SET)).toMatchObject({ accepted: [shot], refused: [] });
});

test('nothing said, nothing is limited: neither in a conversation nor in a room; a disk short of room says so before the upload', () => {
  const huge = new File(['x'], 'huge.csv');
  Object.defineProperty(huge, 'size', { value: 900 * 1024 * 1024 });
  const many = Array.from({ length: 30 }, () => huge);
  expect(admit(many, []).refused).toEqual([]);
  expect(admitToRoom(many, []).refused).toEqual([]);
  expect(admitToRoom(many.slice(0, 2), [], { maxRoomFiles: 1 }).refused).toEqual(['One message carries at most 1 files']);
  const short = "The server does not have enough free storage for this file. Please tell your administrator: huge.csv";
  expect(admit([huge], [], false, { roomBytes: 1024 }).refused).toEqual([short]);
  expect(admitToRoom([huge], [], { roomBytes: 1024 }).refused).toEqual([short]);
});

// 2026-12-28 — a whiteboard file, which is JSON text, was refused because its extension was on no list.
test('a file of any kind is taken, and only the extensions the deployment names are refused', () => {
  const named = (...names: string[]) => names.map((n) => new File(['x'], n));
  const any = ['board.excalidraw', 'bundle.7z', 'Dockerfile', 'report.PDF', 'clip.MP4', 'tool.exe'];
  expect(admit(named(...any), [])).toMatchObject({ accepted: named(...any), refused: [] });
  const { accepted, refused } = admit(named('tool.EXE', 'exe', 'notes.exe.txt', 'clip.mp4'), [], false, { blockedExtensions: ['exe', 'mp4'] });
  expect(accepted.map((f) => f.name)).toEqual(['exe', 'notes.exe.txt']);
  expect(refused).toEqual(['Unsupported format: tool.EXE', 'Unsupported format: clip.mp4']);
});

// The composer itself — paste and drop reach the same gate, and the drop target is marked while files are over it.
let onAttach: ReturnType<typeof vi.fn<(files: File[]) => void>>;

const ownPlace = vi.fn();
const otherPart = vi.fn((e: DragEvent) => e.preventDefault());

beforeEach(() => {
  onAttach = vi.fn();
  ownPlace.mockClear();
  otherPart.mockClear();
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function composer(canAttach = true, images = true) {
  const input = createRef<HTMLTextAreaElement>();
  render(
    <>
      <nav data-testid="rail" />
      <div className="cv">
        <p data-testid="message">message</p>
        <aside data-testid="panel"><iframe title="page" /></aside>
        <div data-testid="own-place" data-takes-files onDrop={ownPlace} />
        <div data-testid="own-pictures" data-takes-files="image/" />
        <div data-testid="other-part" onDragOver={otherPart} onDrop={otherPart} />
        <QuestionInput text="" setText={() => undefined} onSend={() => undefined} empty members={[]} running={false} stopping={false}
          onStop={() => undefined} canAttach={canAttach} images={images} attached={[]} uploading={[]} onAttach={onAttach} onDetach={() => undefined}
          inputRef={input} submitRef={createRef()} />
      </div>
    </>,
  );
  return screen.getByTestId('question-form');
}

const files = (list: File[]) => ({ types: ['Files'], files: list });

const offered = () => screen.queryByTestId('file-drop') !== null;
const over = (el: Element, dataTransfer: object = files([])) => fireEvent.dragOver(el, { dataTransfer });

// The person's own words: before quring the whole conversation but the rail took a dropped file, and then only the input did.
test('files dropped anywhere on the conversation screen attach, and the screen says so while they are over it', () => {
  composer();
  for (const place of ['message', 'panel', 'question-form']) {
    over(screen.getByTestId(place));
    expect(offered()).toBe(true);
    const list = [new File(['region,sales\n'], `${place}.csv`, { type: 'text/csv' }), new File(['PK'], `${place}.zip`)];
    fireEvent.drop(screen.getByTestId(place), { dataTransfer: files(list) });
    expect(onAttach).toHaveBeenLastCalledWith(list);
  }
  expect(onAttach).toHaveBeenCalledTimes(3);
});

test('the mark goes when the files leave the window or are let go, not at a seam between two elements', async () => {
  composer();
  over(screen.getByTestId('message'));
  fireEvent.dragLeave(screen.getByTestId('message'), { dataTransfer: files([]), relatedTarget: screen.getByTestId('panel') });
  // Safari names no element at a seam; the drag that follows says it goes on.
  fireEvent.dragLeave(screen.getByTestId('message'), { dataTransfer: files([]) });
  over(screen.getByTestId('panel'));
  await new Promise((done) => setTimeout(done, 200));
  expect(offered()).toBe(true);

  fireEvent.dragLeave(screen.getByTestId('panel'), { dataTransfer: files([]) });
  await waitFor(() => expect(offered()).toBe(false));

  over(screen.getByTestId('panel'));
  fireEvent.drop(screen.getByTestId('panel'), { dataTransfer: files([]) });
  await waitFor(() => expect(offered()).toBe(false));
});

test('nothing is offered or taken for dragged text, on the rail, or over a place that takes the files itself', () => {
  composer();
  over(screen.getByTestId('message'), { types: ['text/plain'], files: [] });
  expect(offered()).toBe(false);

  over(screen.getByTestId('message'));
  over(screen.getByTestId('rail'));
  expect(offered()).toBe(false);
  fireEvent.drop(screen.getByTestId('rail'), { dataTransfer: files([new File(['x'], 'x.csv')]) });

  over(screen.getByTestId('message'));
  over(screen.getByTestId('own-place'));
  expect(offered()).toBe(false);
  fireEvent.drop(screen.getByTestId('own-place'), { dataTransfer: files([new File(['x'], 'x.svg')]) });
  expect(ownPlace).toHaveBeenCalledTimes(1);
  expect(onAttach).not.toHaveBeenCalled();
});

test('a place that takes pictures keeps a drag of pictures only', () => {
  composer();
  const drag = (...kinds: string[]) => ({ ...files([]), items: kinds.map((type) => ({ kind: 'file', type })) });
  over(screen.getByTestId('own-pictures'), drag('image/png', 'image/jpeg'));
  expect(offered()).toBe(false);
  over(screen.getByTestId('own-pictures'), drag('image/png', 'text/csv'));
  expect(offered()).toBe(true);
});

// The SQL editor prevents the default of every drag, whatever it carries, and would write a dropped file's name into the SQL.
test('a part that answers every drag does not hear of the files, and they attach', () => {
  composer();
  over(screen.getByTestId('other-part'));
  expect(offered()).toBe(true);
  const dropped = [new File(['x'], 'x.csv')];
  fireEvent.drop(screen.getByTestId('other-part'), { dataTransfer: files(dropped) });
  expect(onAttach).toHaveBeenCalledWith(dropped);
  expect(otherPart).not.toHaveBeenCalled();
  over(screen.getByTestId('other-part'), { types: ['text/plain'], files: [] });
  expect(otherPart).toHaveBeenCalledTimes(1);
});

// Chromium on Linux: the pointer moves once more right before the drop.
test('a pointer that moves right before the drop does not lose the files; one that moves with no drop after it ends the drag', async () => {
  composer();
  const list = [new File(['region,sales\n'], 'sales.csv', { type: 'text/csv' })];
  over(screen.getByTestId('message'));
  fireEvent.pointerMove(screen.getByTestId('message'));
  fireEvent.drop(screen.getByTestId('message'), { dataTransfer: files(list) });
  expect(onAttach).toHaveBeenCalledWith(list);
  await waitFor(() => expect(offered()).toBe(false));
  over(screen.getByTestId('message'));
  fireEvent.pointerMove(screen.getByTestId('message'));
  await waitFor(() => expect(offered()).toBe(false));
});

test('files dragged in right over a page beside the conversation let the pointer through that page; a page elsewhere says nothing', async () => {
  composer();
  const cv = document.querySelector<HTMLElement>('.cv')!;
  const told = (source: Window | null) => fireEvent(window, new MessageEvent('message', { data: { type: FRAME_FILE_DRAG }, source }));
  told(window);
  expect(cv.dataset.fileDrag).toBeUndefined();
  told(screen.getByTitle<HTMLIFrameElement>('page').contentWindow);
  expect(cv.dataset.fileDrag).toBe('true');
  fireEvent.pointerMove(document.body);
  await waitFor(() => expect(cv.dataset.fileDrag).toBeUndefined());
});

test('a file let go where nothing takes it is not left to the browser; dragged text is', () => {
  refuseStrayFiles();
  composer(false);
  for (const place of ['rail', 'message']) {
    expect(over(screen.getByTestId(place))).toBe(false);
    expect(fireEvent.drop(screen.getByTestId(place), { dataTransfer: files([]) })).toBe(false);
  }
  expect(offered()).toBe(false);
  expect(over(screen.getByTestId('rail'), { types: ['text/plain'], files: [] })).toBe(true);
});

test('a pasted screenshot attaches; without a workspace nothing is taken and the paste goes on as text', () => {
  composer();
  fireEvent.paste(screen.getByLabelText('Message'), { clipboardData: clip([png], {}) });
  expect(onAttach).toHaveBeenCalledTimes(1);
  cleanup();

  const form = composer(false);
  fireEvent.paste(screen.getByLabelText('Message'), { clipboardData: clip([png], {}) });
  over(form);
  fireEvent.drop(form, { dataTransfer: files([new File(['x'], 'x.csv')]) });
  expect(onAttach).toHaveBeenCalledTimes(1);
  expect(offered()).toBe(false);
});

// CW-I20 — where image attachment is closed, an image is refused by name by every way in, a paste included.
test('without images offered a pasted screenshot is refused by name and nothing is attached', async () => {
  composer(true, false);
  fireEvent.paste(screen.getByLabelText('Message'), { clipboardData: clip([png], {}) });
  expect(onAttach).not.toHaveBeenCalled();
  expect(await screen.findByText(/^Images cannot be attached .*: /)).toBeTruthy();
});

test('an image has no cap of its own, and is refused only where image attachment is closed', () => {
  const shot = new File(['x'], 'shot.png', { type: 'image/png' });
  Object.defineProperty(shot, 'size', { value: 5 * 1024 * 1024 + 1 });
  expect(admit([shot], [], true).refused).toEqual([]);
  expect(admit([shot], [], false).refused).toEqual([expect.stringMatching(/^Images cannot be attached .*: shot\.png$/)]);
});

test('a webpage copy with both text and an inline image keeps the text paste and attaches the image when offered', () => {
  composer(true, true);
  const input = screen.getByLabelText('Message');
  const event = new Event('paste', { bubbles: true, cancelable: true });
  Object.defineProperty(event, 'clipboardData', {
    value: clip([png], { 'text/plain': 'copied webpage text', 'text/html': '<p>copied webpage text <img src="https://example.com/a.png"></p>' }),
  });
  input.dispatchEvent(event);
  expect(event.defaultPrevented).toBe(false);
  expect(onAttach).toHaveBeenCalledTimes(1);
});

test('a webpage copy with both text and an inline image keeps the text paste silently when images are not offered', () => {
  composer(true, false);
  const input = screen.getByLabelText('Message');
  // Toasts outlive a test's cleanup — an earlier test's refusal may still stand, so count only what this paste adds.
  const refusals = () => screen.queryAllByText(/^Images cannot be attached /).length;
  const before = refusals();
  const event = new Event('paste', { bubbles: true, cancelable: true });
  Object.defineProperty(event, 'clipboardData', {
    value: clip([png], { 'text/plain': 'copied webpage text', 'text/html': '<p>copied webpage text <img src="https://example.com/a.png"></p>' }),
  });
  input.dispatchEvent(event);
  expect(event.defaultPrevented).toBe(false);
  expect(onAttach).not.toHaveBeenCalled();
  expect(refusals()).toBe(before);
});
