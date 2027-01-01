// Purpose: invariant — a tool call whose tool names a screen for its result is drawn by that screen in the conversation, as whoever looks:
// the screen is read from the agent, framed with scripts only, and given the call's own arguments; a call that failed, or whose tool names
// no screen, has no frame. The card knows no tool's name.
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { ToolScreen } from './ToolCard';
import { ChatState } from './workspace/state';
import type { ToolCallEntry } from './types';

const { readUiResource, handUiResource } = vi.hoisted(() => ({ readUiResource: vi.fn(), handUiResource: vi.fn(async () => '/api/canvas-frames/t1') }));
vi.mock('../host/uiResource', () => ({ readUiResource, handUiResource }));

const base: ToolCallEntry = { type: 'toolCall', id: 'tc1', name: 'ShowThings', state: 'ok' };

beforeEach(() => {
  ChatState.currentSessionId = 's1';
  readUiResource.mockReset();
  readUiResource.mockResolvedValue({ uri: 'ui://acme/things', mimeType: 'text/html;profile=mcp-app', html: '<body>things</body>' });
});
afterEach(() => {
  cleanup();
  ChatState.currentSessionId = null;
});

test('a finished call with a screen is framed, from the address the server named', async () => {
  const { container } = render(<ToolScreen tool={{ ...base, screen: { uri: 'ui://acme/things', input: { table: 'Orders' } } }} />);

  await waitFor(() => expect(container.querySelector('iframe')).not.toBeNull());
  expect(readUiResource).toHaveBeenCalledWith('s1', 'ui://acme/things');
  expect(container.querySelector('iframe')!.getAttribute('sandbox')).toBe('allow-scripts');
  expect(screen.getByTestId('tool-screen')).toBeTruthy();
});

test('a call with no screen, or one that failed or still runs, has no frame', () => {
  const { container, rerender } = render(<ToolScreen tool={base} />);
  expect(container.querySelector('iframe')).toBeNull();

  rerender(<ToolScreen tool={{ ...base, state: 'fail', screen: { uri: 'ui://acme/things', input: {} } }} />);
  rerender(<ToolScreen tool={{ ...base, state: 'run', screen: { uri: 'ui://acme/things', input: {} } }} />);

  expect(readUiResource).not.toHaveBeenCalled();
  expect(container.querySelector('iframe')).toBeNull();
});
