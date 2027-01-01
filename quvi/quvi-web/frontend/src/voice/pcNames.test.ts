// boundary — the server can leave out only what the page gave it a version without.
// Rule: PCF-I20
import { afterEach, expect, it, vi } from 'vitest';
import type { AppWindow } from '../screen/windows';
import { Kept } from './kept';
import { briefFor } from './page';
import { flagged, knowNames, namesKnown, namesTold } from './pcNames';
import type { Line } from './said';

const keep = vi.hoisted(() => vi.fn(async (..._: unknown[]) => undefined));
vi.mock('../session/api', async (load) => ({ ...(await load<object>()), keepVoiceTalk: keep }));

const plain: AppWindow = { id: 3, about: 'Open files', shown: true, lines: ['May I read these files?'], buttons: [{ name: 'Open' }], onAsking: ['names'] };
const asked: AppWindow = { ...plain, lines: [...plain.lines, 'D:\\Pay (2026)\\wage_list.xlsx', '급여대장.xlsx'], onAsking: undefined };

afterEach(() => { knowNames([]); keep.mockClear(); });

it('gives the server what is kept of a talk without what the voice said once it knew names, and the words of the person whole', async () => {
  const kept = new Kept({ conversation: async () => 'c1', gone: () => undefined });
  const lines: Line[] = [{ by: 'person', text: 'What does it ask?', at: 1 }, { by: 'you', text: 'Let me look.', at: 2 }];
  lines.forEach((line) => kept.put(flagged(line)));
  await kept.save();
  expect(keep.mock.calls[0][4]).toBeUndefined();

  namesTold(plain, asked);
  // The same line grows on after the window was read, and says a name its own way.
  lines[1].text += ' It is about the wages.';
  lines.push({ by: 'person', text: 'Open the wages then', at: 3 });
  lines.slice(1).forEach((line) => kept.put(flagged(line)));
  await kept.save();
  const [, , whole, , without] = keep.mock.calls[1] as [string, string, object[], boolean, { text: string }[]];
  expect(whole).toEqual([{ by: 'person', text: 'What does it ask?', at: 1 }, { by: 'voice', text: 'Let me look. It is about the wages.', at: 2 }, { by: 'person', text: 'Open the wages then', at: 3 }]);
  expect(without.map((line) => line.text)).toEqual(['What does it ask?', expect.not.stringContaining('wages'), 'Open the wages then']);
});

it('gives a request without the names as well, however the voice wrote them, once it knew them', async () => {
  const said = [{ text: 'Is that the right one?', reply: 'It is 급여대장.' }];
  expect(await briefFor(null, 'Read wage list.xlsx', said)).not.toHaveProperty('withoutPcNames');

  namesTold(plain, asked);
  const { text, spoken, withoutPcNames } = await briefFor(null, 'Open D:\\Pay (2026)\\wage_list.xlsx, the Wage List and 급여 대장', said, [], { next: ['Sum up 급여대장.xlsx'] });
  expect(text).toContain('wage_list');
  expect(spoken).toContain('It is 급여대장.');
  expect(JSON.stringify(withoutPcNames)).not.toMatch(/wage|pay|급여/i);
  expect(withoutPcNames?.text).toMatch(/^Open /);
  expect(withoutPcNames?.spoken).toContain('Is that the right one?');
  expect(namesKnown()).not.toContain('Open files');
});
