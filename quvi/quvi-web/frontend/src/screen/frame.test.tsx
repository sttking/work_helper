// Purpose: invariant — a part of the frame is worked on the person's words the way their press does it, and is told as done only when the
// screen stands so; a part that is not on the screen is told as not there.
// Rule: QAP-C29, SHL-C30
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { AppScreen } from '../AppScreen';
import { WorkspacePanel } from '../session/workspace/WorkspacePanel';
import { Workspace } from '../session/workspace/workspace';
import { Shell } from '../shell/Shell';
import { resetWorkPane } from '../shell/workPane';
import { usePath } from '../shell/router';
import { getThemeId, setTheme } from '../theme';
import { arrange, frameNow, useFramePart, type FrameDid } from './frame';
import { act as step } from './hands';

let saves: boolean;
const saved: unknown[] = [];

beforeEach(() => {
  saves = true;
  saved.length = 0;
  window.localStorage.clear();
  window.history.replaceState(null, '', '/session/c1');
  setTheme('light');
  resetWorkPane();
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/settings' && init?.method === 'POST') {
      saved.push(JSON.parse(String(init.body)));
      return new Response('{}', { status: saves ? 200 : 500 });
    }
    return new Response(JSON.stringify(url.startsWith('/api/sessions') ? { items: [] } : {}), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  Workspace.reset();
  vi.unstubAllGlobals();
  window.history.replaceState(null, '', '/');
});

async function says(part: string, way: string): Promise<FrameDid> {
  // Within `act` React draws nothing until it ends, and what is read is what was drawn.
  const env = globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean };
  env.IS_REACT_ACT_ENVIRONMENT = false;
  try {
    return await arrange(part, way);
  } finally {
    env.IS_REACT_ACT_ENVIRONMENT = true;
  }
}

test('the work pane and the sidebar open and close, are kept as after a press, and one that stands so is told as unchanged', async () => {
  render(<Shell path="/session/c1" title="" apps={[]}>x</Shell>);
  expect(await says('work_pane', 'open')).toBe('ok');
  expect(screen.getByTestId('work-pane')).toBeTruthy();
  expect(window.localStorage.getItem('quvi.workPane')).toBe('1');
  expect(await says('work_pane', 'open')).toBe('there');
  expect(await says('work_pane', 'closed')).toBe('ok');
  expect(frameNow()).toMatchObject({ work_pane: 'closed', sidebar: 'open' });

  expect(await says('sidebar', 'other')).toBe('ok');
  expect(document.documentElement.classList.contains('gnb-collapsed')).toBe(true);
  fireEvent.click(document.getElementById('gnbToggle')!);
  expect(frameNow().sidebar).toBe('open');
});

test('no work pane is told of on a screen that has none', async () => {
  render(<Shell path="/settings" title="" apps={[]}>x</Shell>);
  expect(frameNow()).not.toHaveProperty('work_pane');
  expect(await says('work_pane', 'open')).toBe('not-here');
});

test('dark and light are kept in the account, and when that fails the screen stands as before and it is told so', async () => {
  expect(await says('theme', 'dark')).toBe('ok');
  expect(saved).toEqual([expect.objectContaining({ theme: 'dark' })]);
  expect(document.documentElement.dataset.theme).toBe('dark');
  expect(await says('theme', 'other')).toBe('ok');
  expect(getThemeId()).toBe('light');

  setTheme('dracula');
  expect(await says('theme', 'dark')).toBe('there');
  saves = false;
  expect(await says('theme', 'light')).toBe('failed');
  expect(getThemeId()).toBe('dracula');
});

test('the Canvas is made wide only while it is open', async () => {
  render(<WorkspacePanel />);
  expect(await says('canvas_size', 'wide')).toBe('not-here');
  act(() => Workspace.open());
  expect(await says('canvas_size', 'wide')).toBe('ok');
  expect(Workspace.full).toBe(true);
  expect(await says('canvas_size', 'normal')).toBe('ok');
  expect(Workspace.full).toBe(false);
});

test('a phone has no wider Canvas', async () => {
  vi.stubGlobal('matchMedia', (query: string) => ({ matches: query.includes('767px'), addEventListener() {}, removeEventListener() {} }));
  render(<WorkspacePanel />);
  act(() => Workspace.open());
  expect(frameNow()).not.toHaveProperty('canvas_size');
  expect(await says('canvas_size', 'wide')).toBe('not-here');
  expect(Workspace.full).toBe(false);
});

const app = { id: 'sales', name: 'Sales', icon: 'chart', rail: 'main', bundleHash: 'a'.repeat(64) };

test('the sidebar is not there while an app fills the window', async () => {
  window.history.replaceState(null, '', '/app/sales?view=fill');
  const App = () => { usePath(); return <Shell path="/app/sales" title="" apps={[]}><AppScreen app={app} appsOrigin="" /></Shell>; };
  render(<App />);
  expect(frameNow()).not.toHaveProperty('sidebar');
  expect(await says('sidebar', 'open')).toBe('not-here');
  expect(await says('app_view', 'normal')).toBe('ok');
  expect(await says('sidebar', 'open')).toBe('there');
});

test('an app fills the window and comes back', async () => {
  window.history.replaceState(null, '', '/app/sales');
  const App = () => { usePath(); return <AppScreen app={app} appsOrigin="" />; };
  render(<App />);
  expect(await says('app_view', 'fill')).toBe('ok');
  expect(window.location.search).toBe('?view=fill');
  expect(await says('app_view', 'normal')).toBe('ok');
  expect(window.location.search).toBe('');
});

test('a dialog holds the frame but not its colours, and what the screen does not take is not told as done', async () => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'performance'] });
  const Stuck = () => { useFramePart('sidebar', 'open', () => undefined); return null; };
  render(<Stuck />);
  const did = arrange('sidebar', 'closed');
  await vi.advanceTimersByTimeAsync(3_000);
  expect(await did).toBe('stayed');
  vi.useRealTimers();
  render(<div aria-modal="true" />);
  expect(await says('sidebar', 'closed')).toBe('held');
  expect(await says('theme', 'dark')).toBe('ok');
});

test('a part or a way there is not is refused, and the hands say why', async () => {
  for (const [ref, value] of [['logout', 'open'], ['toString', 'other'], ['theme', 'nord'], ['theme', '']]) {
    expect(await step({ action: 'arrange', ref, value })).toMatchObject({ ok: false, reason: 'wrong-action' });
  }
  expect(await step({ action: 'arrange', ref: 'app_view', value: 'fill' })).toMatchObject({ ok: false, reason: 'not-here', error: expect.any(String) });
});
