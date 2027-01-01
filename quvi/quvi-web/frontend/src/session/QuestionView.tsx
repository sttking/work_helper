import { useState } from 'react';
import { t } from '../i18n';
import { AskQuestion, type AskQuestionPick } from '../components/AskQuestion';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { AnsweredQuestion } from './AnsweredQuestion';
import type { AnswerPart, QuestionEntry } from './types';

export type AnswerFn = (id: string, answer: string, parts?: AnswerPart[]) => void;

/**
 * 사람에게 묻는 질문. 열린 질문은 질문 카드(`AskQuestion`)로 서고, 답한 질문은 에이전트와 사람의 말풍선으로 남는다. 답은 이 카드에서만
 * 온다 — 입력창에 쓴 말은 카드를 닫지 않는다.
 */
export function QuestionView({ question, onAnswer }: { question: QuestionEntry; onAnswer: AnswerFn }) {
  const [answer, setAnswer] = useState('');
  if (question.state !== 'open') return <AnsweredQuestion question={question} />;
  if (question.kind === 'ask' && question.questions && question.questions.length > 0) {
    return (
      <AskQuestion key={question.id} questions={question.questions}
        onAnswer={(text, picks) => onAnswer(question.id, text, picks.map(answerPart))} />
    );
  }
  if (question.kind === 'form') {
    return <Card className="cv-question" data-state="open">{question.prompt} — {t('session.question.formUnsupported')}</Card>;
  }
  return (
    <Card className="cv-question" data-state="open">
      <form
        onSubmit={(e) => {
          e.preventDefault();
          if (answer.trim() !== '') onAnswer(question.id, answer.trim());
        }}
      >
        <p className="cv-question-prompt">{question.prompt}</p>
        <div className="cv-question-row">
          <label className="ask-question__write">
            <input className="ask-question__other" type="text" placeholder={t('session.question.answerLabel')} aria-label={t('session.question.answerLabel')}
              data-voice-writes="card" value={answer} onChange={(ev) => setAnswer(ev.target.value)} />
          </label>
          <Button type="submit" variant="primary" size="sm" disabled={answer.trim() === ''}>{t('session.question.answer')}</Button>
        </div>
      </form>
    </Card>
  );
}

function answerPart(pick: AskQuestionPick): AnswerPart {
  const text = pick.other.trim();
  return text === '' ? { selected: pick.labels } : { selected: pick.labels, text };
}
