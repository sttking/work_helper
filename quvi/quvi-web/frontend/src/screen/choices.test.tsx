// Purpose: invariant — asked in words, what answers is picked as by the person's own hand, told as picked only when it stands, and out of reach while they could not pick it either.
// Rule: QAP-C29
import { useState } from 'react';
import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { AnswerPicker } from '../session/chat/AnswerPicker';
import type { ModelChoice } from '../session/chat/ModelPicker';
import { act, shownNow } from './hands';

const width = (phone: boolean) => vi.stubGlobal('matchMedia', (query: string) => ({ matches: phone && query.includes('767px'), addEventListener() {}, removeEventListener() {} }));
afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.useRealTimers(); });

const OFFERED = { models: [{ id: 'a', name: 'Alpha', provider: 'one' }, { id: 'b', name: 'Beta', provider: 'one' }], defaultModelId: 'a' };
function Composer({ keeps = true, disabled, waits, slow }: { keeps?: boolean; disabled?: boolean; waits?: boolean; slow?: boolean }) {
  const [busy, setBusy] = useState(false);
  const [model, setModel] = useState<string | null>('a');
  const [effort, setEffort] = useState<'high' | null>(null);
  const [runs, setRuns] = useState<'native' | 'claude'>('native');
  const choose = (c: ModelChoice) => {
    if (waits || slow) setBusy(true);
    if (slow) setTimeout(() => { setModel('model' in c ? c.model : model); setEffort('effort' in c ? c.effort as 'high' | null : effort); setBusy(false); }, 60);
    else keep(c);
  };
  const keep = (c: ModelChoice) => { if (!keeps) return; if ('model' in c) setModel(c.model); else if ('effort' in c) setEffort(c.effort as 'high' | null); };
  return (
    <main>
      <AnswerPicker disabled={disabled || busy} orchestrator={{ available: ['native', 'claude'], value: runs, onChoose: (o) => setRuns(o as 'native' | 'claude') }}
        model={{ effort, accountDefault: null, orchestrator: runs, offered: OFFERED as never, model, onChoose: choose }} />
    </main>
  );
}
const offering = (option: string) => shownNow().items.find((one) => one.options?.some((name) => name.includes(option)))!;
const pick = async (option: string) => {
  const item = offering(option);
  // Not inside React's own `act`, which draws nothing until it ends.
  return act({ action: 'choose', ref: item.ref, value: item.options!.find((name) => name.includes(option))! });
};

it.each([false, true])('picks one of several lists under a button and leaves the others, phone: %s', async (phone) => {
  width(phone);
  render(<Composer />);
  expect(offering('Beta').value).toContain('Alpha');
  expect(await pick('Beta')).toEqual({ ok: true });
  expect(await pick('High')).toEqual({ ok: true });
  expect(offering('Beta').value).toMatch(/Beta.*High/);
  expect(await pick('Beta')).toMatchObject({ ok: false, reason: 'there' });
  expect(await pick('Claude Code')).toEqual({ ok: true });
  expect(screen.queryByRole('menu')).toBeNull();
});

it('does not say that it was picked when it was refused', async () => {
  width(false);
  render(<Composer keeps={false} />);
  expect(await pick('Beta')).toMatchObject({ ok: false, reason: 'stayed' });
  expect(offering('Beta').value).toContain('Alpha');
});

// A model that was named in words is offered only to be put back, so its list goes away with it.
it.each([false, true])('tells the default as picked when its list goes away with that, phone: %s', async (phone) => {
  width(phone);
  function Named({ keeps }: { keeps: boolean }) {
    const [model, setModel] = useState<string | null>('opus-x');
    return <main><AnswerPicker model={{ effort: null, accountDefault: null, orchestrator: 'claude', model, onChoose: (c) => { if (keeps && 'model' in c) setModel(c.model); } }} /></main>;
  }
  const back = () => { const [item] = shownNow().items; return act({ action: 'choose', ref: item.ref, value: item.options![0] }); };
  const { unmount } = render(<Named keeps />);
  expect(await back()).toEqual({ ok: true });
  expect(shownNow().items[0].options!.join()).not.toContain('opus-x');
  unmount();
  render(<Named keeps={false} />);
  expect(await back()).toMatchObject({ ok: false, reason: 'stayed' });
});

it('says neither done nor failed while the server has not answered', async () => {
  width(false);
  render(<Composer keeps={false} waits />);
  expect(await pick('Beta')).toMatchObject({ ok: false, reason: 'on-its-way' });
});

// The conversation keeps model and effort together, as last drawn, so two at once would lose one.
it('keeps both of two that are picked at once', async () => {
  width(false);
  render(<Composer slow />);
  const { ref, options } = offering('Beta');
  const [beta, high] = ['Beta', 'High'].map((option) => options!.find((name) => name.includes(option))!);
  expect(await Promise.all([act({ action: 'choose', ref, value: beta }), act({ action: 'choose', ref, value: high })])).toEqual([{ ok: true }, { ok: true }]);
  expect(offering('Beta').value).toMatch(/Beta.*High/);
});

it('is out of reach while an answer runs', () => {
  width(false);
  render(<Composer disabled />);
  expect(shownNow().items).toEqual([]);
});
