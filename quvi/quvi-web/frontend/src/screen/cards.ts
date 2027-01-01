// What the cards that wait on this page say, whole, for whoever talks with the person about them. The words that go along with every
// message (`situation.ts`) hold only what each card is about.

import { t } from '../i18n';

export interface CardWords {
  kind: 'confirmation' | 'question';
  about: string;
  /** The number the card is called by. */
  no?: string;
  /** It is the one that is drawn; the others of the line wait behind it. */
  drawn: boolean;
  /** What is written on it. Never what the person typed into it, nor the value of a secret. */
  says: Record<string, unknown>;
  /** Of a page that a server drew for it, which stands inside the card; null while it has not come up. */
  page?: () => HTMLIFrameElement | null;
  /** Draws it in place of the one that is drawn. */
  show?: () => void;
}

let read: (() => CardWords[]) | null = null;
/** Questions in a dialog of their own, the one on top last. */
const dialogs: CardWords[] = [];

/** Until the returned is called. */
export function offerCards(how: () => CardWords[]): () => void {
  read = how;
  return () => { if (read === how) read = null; };
}

/** A dialog that asks what a card asks, until the returned is called. Nothing behind it can be pressed, so it alone counts as drawn. */
export function offerDialog(asks: Pick<CardWords, 'about' | 'says'>): () => void {
  const card: CardWords = { kind: 'confirmation', drawn: true, ...asks };
  dialogs.push(card);
  return () => { if (dialogs.includes(card)) dialogs.splice(dialogs.indexOf(card), 1); };
}

/** The card that is drawn, when a page stands in it. */
export const drawnWithPage = () => waiting().find((card): card is CardWords & { page: NonNullable<CardWords['page']> } => card.drawn && card.page !== undefined) ?? null;

/** What the cards that wait and are not drawn are about. */
export const cardsBehind = () => waiting().filter((card) => !card.drawn).map((card) => (card.no ? `${card.no} ${card.about}` : card.about));

/** `which` without the words that only say that a card's number is meant: "card 3", "no. 3". */
function withoutCardWords(which: string): string {
  const words = t('voice.card.number').split(',').map(plain).sort((a, b) => b.length - a.length);
  let left = plain(which);
  for (;;) {
    const word = words.find((one) => left.startsWith(one) || left.endsWith(one));
    if (!word) return left;
    left = left.startsWith(word) ? left.slice(word.length) : left.slice(0, -word.length);
  }
}

/** The number, when `which` is a card's number and nothing else: "3", "#3", "card 3". A month or a quarter is a word of what a card is about. */
export const numberIn = (which: string): string | null => /^\d+$/.exec(withoutCardWords(which))?.[0] ?? null;

/** A card that is drawn anew mostly stands after this. On a busy machine it is looked for again, so many times at most. */
const DRAWN_MS = 80;
const DRAWN_LOOKS = 25;

/** Has the one card drawn that `which` names, by number or by its words; with no words the one in front. False when none or several are meant, or it does not come up. */
export async function bringForward(which: string): Promise<boolean> {
  if (dialogs.length > 0) return false;
  const found = which ? cardsCalled(which) : waiting().filter((card) => card.show).slice(0, 1);
  if (found.length !== 1) return false;
  const [card] = found;
  if (card.drawn) return true;
  if (!card.show || (!which && waiting().some((one) => one.drawn))) return false;
  card.show();
  // Until it stands, the buttons on the screen are those of the card before it.
  for (let i = 0; i < DRAWN_LOOKS; i++) {
    await new Promise((resolve) => { setTimeout(resolve, DRAWN_MS); });
    if ((which ? cardsCalled(which) : waiting()).some((one) => one.drawn)) return true;
  }
  return false;
}

function waiting(): CardWords[] {
  const cards = read?.() ?? [];
  if (dialogs.length === 0) return cards;
  return [...dialogs.map((card, i) => ({ ...card, drawn: i === dialogs.length - 1 })), ...cards.map((card) => ({ ...card, drawn: false }))];
}

/** So much of all the cards together is told at once; the rest is asked for a card at a time. */
const TOGETHER_MAX = 12_000;

const plain = (text: string) => text.normalize('NFC').toLowerCase().replace(/[\s#]+/g, '');

/** Each that waits, the drawn one first. A card that no longer fits keeps its name and says that it is to be asked for. */
export function cardsNow(): (Omit<CardWords, 'says' | 'show'> & { says?: CardWords['says']; more?: string })[] {
  let left = TOGETHER_MAX;
  return waiting().sort((a, b) => Number(b.drawn) - Number(a.drawn)).map(({ show: _show, ...card }, i) => {
    left -= JSON.stringify(card.says).length;
    if (i === 0 || left >= 0) return card;
    const { says: _, ...rest } = card;
    return { ...rest, more: 'Left out for its length. Call read_cards with this card to read it.' };
  });
}

/** The cards that `which` names, by number or by words of what they are about or say, each whole. */
export function cardsCalled(which: string): CardWords[] {
  const all = waiting();
  const wanted = plain(which);
  if (wanted === '') return [];
  const number = withoutCardWords(which);
  const byNumber = all.filter((card) => card.no !== undefined && [wanted, number].includes(plain(card.no)));
  if (byNumber.length > 0) return byNumber;
  const byName = all.filter((card) => plain(card.about).includes(wanted));
  return byName.length > 0 ? byName : all.filter((card) => plain(JSON.stringify(card.says)).includes(wanted));
}
