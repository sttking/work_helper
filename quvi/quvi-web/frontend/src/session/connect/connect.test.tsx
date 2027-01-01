// invariant — where an answer or a warning carries this server's own consent link, a card stands in its place: one card a
// server, opening the link in a new window, and saying the account is connected only when the viewer's own connection says so
// and is newer than the link. An address of any other origin, a person's own words and the rest of the answer stay as written.
import markedSource from '@vendor/shared-js/vendor/marked.min.js?raw';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { ComponentProps } from 'react';
import { afterEach, beforeAll, beforeEach, expect, test, vi } from 'vitest';
import { TheirWords } from '../../messages/RoomWords';
import type { RoomMessage } from '../../messages/api';
import { t } from '../../i18n';
import { SessionScreen } from '../SessionScreen';
import { WorkLog } from '../WorkLog';
import { AnswerText } from '../answer/AnswerText';
import { renderMarkdown } from '../answer/markdown-renderer';
import type { Row } from '../reducer';
import type { StreamEvent } from '../types';
import { ConnectCard } from './ConnectCard';
import { connectedSince, forgetConnections, type Connection } from './connections';
import { consentLinkOf, splitAnswer, splitNotice, withoutConsentLinks } from './consent';

vi.mock('../answer/vendor', () => ({ loadMarkdown: () => Promise.resolve(), loadChart: vi.fn(), loadMermaid: vi.fn() }));

const MINUTE = 60_000;
let connections: Connection[] | number;
let push: (event: StreamEvent) => void;
let reads: number;

function linkTo(server: string, { ref = `ref-${server}`, issued = Date.now(), origin = window.location.origin, body = {} } = {}) {
  const text = JSON.stringify({ h: 'ticket-1', s: `https://${server}.example/mcp`, c: ref, iat: Math.floor(issued / 1000),
    exp: Math.floor(issued / 1000) + 15 * 60, ...body });
  return `${origin}/api/mcp-oauth/authorize?ticket=mcp-consent.${btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')}.Ab_c-1`;
}
const sentence = (name: string, link: string) => `MCP 도구 '${name}' 사용에는 계정 연결이 필요합니다. 다음 링크에서 인증하세요: ${link}`;

beforeAll(() => {
  // The vendor script is a UMD that stands `marked` on the global — what the page's <script> does.
  (0, eval)(markedSource);
});
beforeEach(() => {
  forgetConnections();
  connections = [];
  reads = 0;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url === '/api/auth/token') return new Response(JSON.stringify({ accessToken: 't', expiresIn: 3600 }));
    if (url === '/api/mcp-servers/my-connections') {
      reads++;
      return typeof connections === 'number' ? new Response('{}', { status: connections }) : new Response(JSON.stringify({ items: connections }));
    }
    if (!url.endsWith('/stream')) return new Response('{}');
    return new Response(new ReadableStream<Uint8Array>({
      start(controller) { push = (e) => controller.enqueue(new TextEncoder().encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`)); },
    }), { headers: { 'Content-Type': 'text/event-stream' } });
  }));
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

const off = (name: string): Connection => ({ serverName: name, ref: `ref-${name}`, connected: false });
const on = (name: string, at: number): Connection => ({ ...off(name), connected: true, connectedAt: new Date(at).toISOString() });

async function conversation(...entries: object[]) {
  const view = render(<SessionScreen id="c1" />);
  await waitFor(() => expect(push).toBeTypeOf('function'));
  await act(async () => {
    push({ seq: 1, type: 'workflow.started', workflowId: 'w1' } as StreamEvent);
    entries.forEach((e, i) => push({ seq: i + 2, type: (e as { type: string }).type === 'notice' ? 'node.completed' : 'message.completed',
      workflowId: 'w1', [(e as { type: string }).type === 'notice' ? 'node' : 'message']: e } as unknown as StreamEvent));
    push({ seq: 90, type: 'workflow.completed', workflowId: 'w1', status: 'completed' } as StreamEvent);
  });
  return view;
}
const answer = (text: string) => ({ type: 'agentMessage', id: 'a1', text, at: Date.now() });

test('the consent answer becomes one card a server, and its button opens the whole link in a new window', async () => {
  connections = [off('flow'), off('q-play-api')];
  const [one, two] = [linkTo('flow'), linkTo('q-play-api')];
  const { container } = await conversation(answer(`${sentence('flow.example', one)}\n\n${sentence('q-play-api', two)}`));

  await waitFor(() => expect(screen.getAllByTestId('connect-open')).toHaveLength(2));
  expect(screen.getAllByTestId('connect-card').map((c) => c.querySelector('b')?.textContent))
    .toEqual(['Connect your flow account', 'Connect your q-play-api account']);
  const buttons = screen.getAllByTestId('connect-open');
  expect(buttons.map((b) => b.getAttribute('href'))).toEqual([one, two]);
  expect(buttons.every((b) => b.getAttribute('target') === '_blank' && b.getAttribute('rel') === 'noopener noreferrer')).toBe(true);
  expect(container.textContent).not.toContain('ticket=');
  expect(container.querySelector('.message-agent-content')).toBeNull();
});

test('the rest of what the agent wrote stays, and only the address gives its place to the card', async () => {
  connections = [off('flow')];
  const link = linkTo('flow');
  const { container } = await conversation(answer(`**flow** 연결이 필요해요: ${link}\n\n- 끝나면 다시 물어봐 주세요`));

  await screen.findByTestId('connect-open');
  const said = container.querySelector('.message-agent-content') as HTMLElement;
  expect(said.textContent).toContain('flow 연결이 필요해요: the card below');
  expect(said.textContent).toContain('끝나면 다시 물어봐 주세요');
  expect(container.textContent).not.toContain('ticket=');
});

test('a line that is only a label and its link goes with the link; every other word stays', () => {
  const said = (text: string) => {
    const box = document.createElement('div');
    box.innerHTML = withoutConsentLinks(renderMarkdown(text), 'HERE');
    return box.textContent?.replace(/\s+/g, ' ').trim();
  };
  const [one, two] = [linkTo('flow'), linkTo('q-play-api')];
  expect(said(`Connect both.\n\n- flow: ${one}\n- [Connect q-play-api](${two})\n\nThen ask again.`)).toBe('Connect both. Then ask again.');
  expect(said(`- flow (project tool): ${one}\n- keep me`)).toBe('flow (project tool): HERE keep me');
  expect(said(`Press [Connect flow](${one}) and come back.`)).toBe('Press Connect flow and come back.');
  expect(splitAnswer(`- flow: ${one}\n- [Connect](${two})`)).toMatchObject({ text: '', links: [{ ref: 'ref-flow' }, { ref: 'ref-q-play-api' }] });
});

test('a warning that a server is not connected is a card too', async () => {
  connections = [off('flow')];
  await conversation({ type: 'notice', id: 'n1', level: 'warn', text: sentence('flow', linkTo('flow')) }, answer('답이에요'));
  expect((await screen.findByTestId('connect-open')).getAttribute('href')).toContain('ticket=');
  expect(screen.getByText('답이에요')).toBeTruthy();
});

test('in a room the agent\'s words get the card and a person\'s do not', async () => {
  connections = [off('flow')];
  const link = linkTo('flow');
  const words = (type: 'agent' | 'user') => ({ id: type, type, authorId: type, authorName: type, text: sentence('flow', link), at: 1 }) as unknown as RoomMessage;
  const files = { reads: () => undefined, onOpen: () => undefined, onDownload: () => undefined } as unknown as Omit<ComponentProps<typeof TheirWords>, 'message' | 'head' | 'named'>;
  const { container, unmount } = render(<TheirWords message={words('user')} head named {...files} />);
  expect(screen.queryByTestId('connect-card')).toBeNull();
  expect(container.textContent).toContain(link);
  unmount();
  render(<TheirWords message={words('agent')} head named {...files} />);
  expect((await screen.findByTestId('connect-open')).getAttribute('href')).toBe(link);
});

test('the work log shows the card for what was said and warned on the way', async () => {
  connections = [off('flow'), off('q-play-api')];
  const row = (key: string, entry: object) => ({ key, workflowId: 'w1', entry }) as unknown as Row;
  render(<WorkLog workflowId="w1" live={false} renderTool={() => null} onClose={() => undefined} entries={[
    row('n', { type: 'notice', id: 'n', level: 'warn', text: sentence('flow', linkTo('flow')) }),
    row('m', { type: 'agentMessage', id: 'm', text: `First connect it: ${linkTo('q-play-api')}` }),
    row('t', { type: 'toolCall', id: 't', name: 'X', state: 'ok' }),
  ]} />);
  await waitFor(() => expect(screen.getAllByTestId('connect-open')).toHaveLength(2));
  expect(screen.getByTestId('work-log').textContent).toContain('First connect it: the card below');
});

test('an address a person typed is never a card', async () => {
  connections = [off('flow')];
  const link = linkTo('flow');
  const { container } = await conversation({ type: 'userMessage', id: 'u1', text: sentence('flow', link), at: 1 }, answer('네'));
  await screen.findByText('네');
  expect(screen.queryByTestId('connect-card')).toBeNull();
  expect(container.querySelector('.message-user-bubble')?.textContent).toContain(link);
});

test('only this server\'s own consent address with a ticket the card can read is taken', () => {
  expect(consentLinkOf(linkTo('flow'))?.ref).toBe('ref-flow');
  const others = [
    linkTo('flow', { origin: 'https://evil.example' }),
    linkTo('flow', { origin: `${window.location.origin}.evil.example` }),
    linkTo('flow').replace('/api/mcp-oauth/authorize', '/api/mcp-oauth/authorize/x'),
    linkTo('flow').replace('://', '://user@'),
    // 카드가 생기기 전에 저장된 대화의 표에는 c 가 없다.
    linkTo('flow', { body: { c: undefined } }),
    `${window.location.origin}/api/mcp-oauth/authorize?ticket=t1`,
  ];
  for (const address of others) {
    expect(consentLinkOf(address)).toBeNull();
    const text = sentence('flow', address);
    expect(splitAnswer(text)).toEqual({ text, links: [] });
    expect(withoutConsentLinks(`<a href="${address}">x</a>`, '-')).toContain('<a ');
  }
});

test('a link inside code, and any link where no card stands, is left as written', () => {
  const link = linkTo('flow');
  expect(splitAnswer(`\`${link}\``).links).toEqual([]);
  const { container } = render(<AnswerText text={link} settled />);
  expect(container.querySelector('a')?.getAttribute('href')).toBe(link);
});

test('the pressed card turns into the connected one, with no button, when the person comes back', async () => {
  connections = [off('flow')];
  render(<ConnectCard link={consentLinkOf(linkTo('flow'))!} />);
  fireEvent.click(await screen.findByTestId('connect-open'));
  expect(screen.getByTestId('connect-card').dataset.state).toBe('need');

  connections = [on('flow', Date.now() + 1000)];
  await act(async () => { window.dispatchEvent(new Event('focus')); });
  await waitFor(() => expect(screen.getByTestId('connect-card').dataset.state).toBe('connected'));
  expect(screen.queryByTestId('connect-open')).toBeNull();
  expect(screen.getByTestId('connect-card').textContent).toMatch(/Your flow account is connected\.Connected · \d/);
});

test('while a pressed card waits it asks again by itself, and stops once connected', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  connections = [off('flow')];
  render(<ConnectCard link={consentLinkOf(linkTo('flow'))!} />);
  fireEvent.click(await screen.findByTestId('connect-open'));
  connections = [on('flow', Date.now() + 1000)];
  await act(async () => { await vi.advanceTimersByTimeAsync(5_100); });
  expect(screen.getByTestId('connect-card').dataset.state).toBe('connected');
  const settled = reads;
  await act(async () => { await vi.advanceTimersByTimeAsync(30_000); });
  expect(reads).toBe(settled);
});

test.each<[string, () => Connection[] | number, number, string, boolean]>([
  ['not connected and the link is past its time', () => [off('flow')], 16, 'late', false],
  ['connected before this link was given', () => [on('flow', Date.now() - 60 * MINUTE)], 1, 'again', true],
  ['made for someone else', () => [{ ...off('flow'), ref: 'ref-of-another' }], 1, 'other', false],
  ['the connections could not be read', () => 500, 1, 'unread', true],
  ['neither the connections nor the link is good', () => 500, 16, 'late', false],
])('%s', async (_name, held, ago, state, opens) => {
  connections = held();
  render(<ConnectCard link={consentLinkOf(linkTo('flow', { issued: Date.now() - ago * MINUTE }))!} />);
  await waitFor(() => expect(screen.getByTestId('connect-card').dataset.state).toBe(state));
  expect(screen.queryByTestId('connect-open') !== null).toBe(opens);
  expect(screen.getByTestId('connect-card').textContent).not.toContain('Connected ·');
});

test('the connection list reads as the agent writes it', () => {
  const file = join(__dirname, '../../../../../contracts/fixtures/valid/web-agent.mcp-connection-list.basic.json');
  const { items } = JSON.parse(readFileSync(file, 'utf8')) as { items: Connection[] };
  expect(items.map((c) => [c.serverName, connectedSince(c, 0)])).toEqual([['flow', Date.parse('2026-12-28T02:09:00Z')], ['drawings', null]]);
});

test('a room answer that is only a card is still answered and copied from the card', async () => {
  connections = [off('flow')];
  const onReply = vi.fn();
  const props = { head: true, named: true, onReply } as unknown as Omit<ComponentProps<typeof TheirWords>, 'message'>;
  render(<TheirWords message={{ id: 'a', type: 'agent', authorName: 'agent', text: sentence('flow', linkTo('flow')), at: 1 } as unknown as RoomMessage} {...props} />);
  fireEvent.contextMenu(await screen.findByTestId('connect-card'));
  fireEvent.click(await screen.findByText(t('rooms.reply')));
  expect(onReply).toHaveBeenCalledTimes(1);
});

const WORDS = join(process.cwd(), '../../quvi-agent/src/main/resources/words');
test.each(readdirSync(WORDS))('the sentence of %s gives its place to a card', (file) => {
  const said = JSON.parse(readFileSync(join(WORDS, file), 'utf8'))['oauth.connectFirst'] as string;
  const notice = said.replace('{server}', 'flow').replace('{link}', linkTo('flow'));
  expect(splitNotice(`a\n\n${notice}\n\nb`)).toMatchObject({ text: 'a\n\nb', links: [{ server: 'flow' }] });
});
