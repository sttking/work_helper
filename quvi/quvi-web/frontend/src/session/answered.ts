import en from '../i18n/en.json';
import ko from '../i18n/ko.json';
import { withQuote } from './chat/quote';
import type { Row } from './reducer';
import type { AskedQuestion, QuestionEntry, UserMessageEntry } from './types';

/** 에이전트가 대신 적은 답의 머리(`SubSessionMessages.answered`) — 서버는 그 사람의 언어로 적어 두므로 보는 화면의 언어와 다를 수 있다. */
const BY_AGENT = new RegExp(`^(?:${ko['session.question.byAgent']}|${en['session.question.byAgent']}) — `);
/** 서버가 비밀 값 대신 남기는 글(`CodexSession.SECRET_ANSWER`). */
const SECRET = '••••••';
const RECOMMENDED = /\s*\(recommended\)\s*$/i;

/** 질문 하나와 그 답. `answer` 가 없으면 답이 여기 없다. */
export interface Exchange {
  asked: string;
  answer?: string;
}

export interface Exchanges {
  pairs: Exchange[];
  /** 사람이 아니라 에이전트가 대신 적은 답이다. */
  byAgent: boolean;
  /** 가려진 답이다 — 복사하고 인용할 글이 없다. */
  secret: boolean;
}

const questionsOf = (question: QuestionEntry): AskedQuestion[] => question.questions ?? [];

/** 답 속의 선택지 이름에서 추천 표시를 뗀다 — 사람이 직접 쓴 말은 그대로다. */
function withoutMarks(answer: string, questions: AskedQuestion[]): string {
  const marked = questions.flatMap((q) => q.options ?? []).map((o) => o.label).filter((label) => RECOMMENDED.test(label));
  return marked.reduce((text, label) => {
    const exact = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    return text.replace(new RegExp(`(^|, |\\n)${exact}(?=$|, |\\n)`, 'g'), (_all, before: string) => before + label.replace(RECOMMENDED, ''));
  }, answer);
}

/** `이름: 답` 이 줄마다 선 글을 질문마다의 답으로. 카드는 머리글로, 서버와 에이전트는 질문의 글로 이름을 적는다. 다 맞지 않으면 null. */
function split(answer: string, questions: AskedQuestion[]): string[] | null {
  const said: string[] = [];
  for (const line of answer.split('\n')) {
    const next = questions[said.length];
    const name = next && [`${next.header}: `, `${next.question}: `].find((n) => line.startsWith(n));
    if (name !== undefined) said.push(line.slice(name.length));
    else if (said.length === 0) return null;
    else said[said.length - 1] += `\n${line}`;
  }
  return said.length === questions.length ? said : null;
}

/** 답한 질문을 말풍선으로 그릴 것으로. 어느 답이 어느 질문의 것인지 모르면 질문 전부와 답 전부가 한 짝이다 — 짝을 지어내지 않는다. */
export function exchangesOf(question: QuestionEntry): Exchanges {
  const questions = questionsOf(question);
  const byAgent = BY_AGENT.exec(question.answer ?? '');
  const answer = (question.answer ?? '').slice(byAgent?.[0].length ?? 0);
  const more = { byAgent: byAgent !== null, secret: answer === SECRET };
  if (questions.length > 1) {
    const said = answer === '' ? [] : split(answer, questions);
    if (said) return { ...more, pairs: questions.map((q, i) => ({ asked: q.question, answer: said[i] && withoutMarks(said[i], [q]) })) };
  }
  const asked = questions.length === 1 ? questions[0].question : question.prompt;
  return { ...more, pairs: [{ asked, answer: answer === '' ? undefined : withoutMarks(answer, questions) }] };
}

export interface LaterAnswers {
  /** 답이 된 말의 줄 key → 화면에 설 글. */
  words: ReadonlyMap<string, string>;
  /** 답이 말로 따로 선 질문의 줄 key. */
  questions: ReadonlySet<string>;
}

/**
 * 턴이 기다리지 않은 질문의 답 — 카드에 실리지 않고 `질문: 답` 이라는 사람의 말로 온다. 질문은 이미 제 말풍선으로 서 있으므로 말에는 답만
 * 두고, 그 사이에 다른 말이 끼었으면 질문을 인용으로 세운다.
 */
export function laterAnswers(rows: readonly Row[]): LaterAnswers {
  const words = new Map<string, string>();
  const answered = new Set<string>();
  rows.forEach((row, at) => {
    const question = row.entry as QuestionEntry;
    if (question.type !== 'question' || question.async !== true || question.state !== 'answered') return;
    const questions = questionsOf(question);
    const asked = questions.length === 1 ? questions[0].question : question.prompt;
    let between = false;
    for (const later of rows.slice(at + 1)) {
      const m = later.entry as UserMessageEntry;
      if (m.type === 'userMessage' && m.origin === undefined && !words.has(later.key)) {
        const said = m.text.replace(BY_AGENT, '');
        const several = questions.length > 1 ? split(said, questions) : null;
        if (several || (questions.length < 2 && said.startsWith(`${asked}: `))) {
          const head = BY_AGENT.exec(m.text)?.[0] ?? '';
          const answer = several ? several.map((a, i) => `${questions[i].question}: ${withoutMarks(a, [questions[i]])}`).join('\n')
            : withoutMarks(said.slice(asked.length + 2), questions);
          words.set(later.key, between && !several ? withQuote(head + answer, asked) : head + answer);
          answered.add(row.key);
          return;
        }
      }
      between ||= m.type === 'userMessage' || later.entry.type === 'agentMessage' || later.entry.type === 'question';
    }
  });
  return { words, questions: answered };
}
