// Purpose: flow — a talk with the voice is one folded line in the conversation, opens to who said what, and stays when a question above it is edited.
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { t } from '../i18n';
import { applyEvent, emptySession, retractFrom } from './reducer';
import type { VoiceTalkEntry } from './types';
import { VoiceTalk } from './VoiceTalk';

afterEach(cleanup);
const talk: VoiceTalkEntry = { type: 'voiceTalk', id: 'voice-1', lines: [{ by: 'person', text: 'What changed?', at: 1_785_000_100_000 }, { by: 'voice', text: 'Orders rose.', at: 1_785_000_102_000 }] };

it('is one line until it is opened', () => {
  render(<VoiceTalk talk={talk} />);
  expect(screen.queryByText('Orders rose.')).toBeNull();
  fireEvent.click(screen.getByTestId('voice-talk'));
  expect(screen.getAllByRole('listitem').map((li) => li.dataset.by)).toEqual(['person', 'voice']);
});

it('names who talked to the others in the conversation', () => {
  render(<VoiceTalk talk={talk} person="Ada" />);
  fireEvent.click(screen.getByTestId('voice-talk'));
  expect(screen.getAllByRole('listitem').map((li) => li.querySelector('.voice-talk__by')?.textContent)).toEqual(['Ada', t('session.voiceTalk.voice')]);
});

it('grows in its place, and is not taken back with a question', () => {
  let state = applyEvent(emptySession, { seq: 1, type: 'message.completed', message: { type: 'userMessage', id: 'u1', text: 'q' } }, 0);
  state = applyEvent(state, { seq: 2, type: 'node.completed', node: { ...talk, lines: talk.lines.slice(0, 1) } }, 0);
  state = applyEvent(state, { seq: 3, type: 'message.completed', message: { type: 'userMessage', id: 'u2', text: 'q2' } }, 0);
  state = applyEvent(state, { seq: 4, type: 'node.completed', node: talk }, 0);
  expect(state.entries.map((r) => r.entry.id)).toEqual(['u1', 'voice-1', 'u2']);
  expect((retractFrom(state, 'u1').entries[1].entry as VoiceTalkEntry)).toEqual(talk);
});
