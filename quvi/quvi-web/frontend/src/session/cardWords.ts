import { nameOf, wasOf, willOf } from '../components/ChangeTable';
import { t } from '../i18n';
import { START_VOICE } from '../voice/asked';
import { answeringField, buttonsOf } from './ConfirmForm';
import { plainCard } from './chat/linkify';
import type { AskedBy, AskOpened, ConfirmationEntry, ConfirmationField, QuestionEntry, SessionCard } from './types';
import { firstLine } from './workflows';

// What a card draws, as data for the voice: the same parts `ConfirmationCard`, `MessageCard` and `QuestionView` draw. Read from the card
// and not from the page, so a card that waits behind another one is told as whole as the one in front, and nothing typed is in it.

type Said = Record<string, unknown>;

/** Without the parts that hold nothing. */
const filled = (said: Said): Said => Object.fromEntries(Object.entries(said)
  .filter(([, value]) => value !== undefined && value !== '' && !(Array.isArray(value) && value.length === 0)));

const fieldSaid = (name: string, field: ConfirmationField) => filled({
  name: field.title || name,
  hint: field.description,
  filledInAtFirst: field.default,
  choices: field.oneOf?.map((one) => filled({ name: one.title || one.const, means: one.description }))
    ?? field.enum?.map((value, i) => ({ name: field.enumNames?.[i] || value })),
});

/** By the names that stand on the card: what approves is seldom called so. */
function buttonsSaid({ message, page, form, secretFields, tool }: ConfirmationEntry): Said[] {
  const answering = form && !secretFields?.length ? answeringField(form) : undefined;
  const reject = { name: t(message ? 'confirm.message.dontSend' : 'confirm.reject'), answers: 'reject' };
  // Each choice is a button there, and none is called run.
  if (answering !== undefined) return [...buttonsOf(form!.properties[answering]).map(({ title, meta }) => filled({ name: title, means: meta })), reject];
  const approve = message ? 'confirm.message.send' : page ? 'confirm.page.done' : tool === START_VOICE ? 'confirm.voice.run' : 'confirm.run';
  return [{ name: t(approve), answers: 'approve' }, reject];
}

function confirmationSaid(c: ConfirmationEntry): Said {
  const { message } = c;
  return filled({
    tool: message ? undefined : c.tool,
    text: message ? undefined : c.summary,
    arguments: c.arguments,
    from: c.source,
    changes: c.changes?.filter((change) => !change.kept).map((change) => filled({ what: nameOf(change), from: wasOf(change), to: willOf(change),
      picture: change.picture ? true : undefined })),
    staysAsItIs: c.changes?.filter((change) => change.kept).map((change) => filled({ what: nameOf(change), value: willOf(change) })),
    alsoOnTheCard: c.sections?.map(({ name, items, text }) => filled({ what: name, items, text })),
    warning: c.warning,
    asksFor: Object.entries(c.form?.properties ?? {}).map(([name, field]) => fieldSaid(name, field)),
    secretsToType: c.secretFields?.map((name) => c.secretNames?.[name] ?? name),
    typedOnAnotherPage: c.page ? true : undefined,
    rowsAtMost: c.rowCap,
    buttons: buttonsSaid(c),
    minutesLeft: c.expiresAt === undefined ? undefined : Math.max(0, Math.round((c.expiresAt - Date.now()) / 60_000)),
    ...(message ? { messageTo: message.to, message: message.text, files: message.files?.map((file) => file.name),
      answers: message.replyTo && filled({ from: message.replyTo.author, text: message.replyTo.text }) } : {}),
  });
}

const questionSaid = (q: QuestionEntry): Said => (q.questions?.length ? {
  questions: q.questions.map((one) => filled({
    title: one.header, question: one.question, severalMayBePicked: one.multiSelect || undefined,
    choices: one.options?.map((option) => filled({ name: option.label, means: option.description, shows: option.preview })),
  })),
} : { question: q.prompt });

const askedSaid = (asked: AskedBy) => filled({ by: asked.by, reason: asked.reason, askedBefore: asked.before });

/** @param opened what a card that is opened first shows now */
export function cardSays({ card, asked }: SessionCard, opened?: AskOpened | null): Said {
  return filled({
    asked: asked && askedSaid(asked),
    ...(card.type === 'question' ? questionSaid(card) : confirmationSaid(card)),
    ...(asked?.decides ? { opened: opened?.card ? confirmationSaid(opened.card) : 'Not yet: the person opens it by its button to see what is to be decided.', notice: opened?.message } : {}),
  });
}

/** 물은 것 한 줄. */
export function askedOf(card: SessionCard['card']): string {
  if (card.type === 'question') return firstLine(card.prompt);
  if (card.message) return t(card.message.kind === 'direct' ? 'confirm.message.toPerson' : 'confirm.message.toRoom', { name: card.message.to });
  return plainCard(firstLine((card.summary ?? []).join('\n'))) || card.tool;
}
