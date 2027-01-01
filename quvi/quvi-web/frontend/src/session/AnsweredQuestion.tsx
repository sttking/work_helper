import { Fragment, type ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from '../components/cx';
import { Icon } from '../components/Icon';
import { exchangesOf } from './answered';
import { useBubbleMenu } from './chat/bubbleMenu';
import { useCopy } from './chat/copy';
import { useQuoting } from './chat/quote';
import { SaidAt } from './Said';
import type { QuestionEntry } from './types';

interface Props {
  question: QuestionEntry;
  /** 답한 때. 서버가 싣지 않은 질문에는 없다. */
  at?: number;
  /** 답이 사람의 말로 따로 선다 — 여기에는 질문만 둔다. */
  answeredBelow?: boolean;
  /** 사람이 여럿인 대화에서 말한 이를 함께 그린다. `text` 는 복사하고 인용할 글 — 가려진 답이면 비었다. 없거나 null 을 주면 보통의 말풍선이다. */
  drawAsked?: (words: ReactNode, text: string) => ReactNode;
  drawAnswer?: (words: ReactNode, text: string) => ReactNode;
}

/** 더 답할 수 없는 질문 — 물은 말은 에이전트의 말풍선, 답은 사람의 말풍선이다. 질문이 여럿이면 질문마다 제 답이 바로 아래 선다. */
export function AnsweredQuestion({ question, at, answeredBelow = false, drawAsked, drawAnswer }: Props) {
  const { pairs, byAgent, secret } = exchangesOf(question);
  const passed = !answeredBelow && pairs.every((p) => p.answer === undefined) && !(question.async && question.state === 'answered');
  return (
    <div className="answered-question" data-state={passed ? 'passed' : 'answered'}>
      {pairs.map(({ asked, answer }, i) => (
        <Fragment key={i}>
          {drawAsked?.(<span className="answered-question__words">{asked}</span>, asked) ?? <Asked text={asked} />}
          {answer !== undefined && !answeredBelow && (
            <div className="answered-question__answer">
              {byAgent && <span className="said-by" data-testid="answered-by-agent">{t('session.question.byAgent')}</span>}
              {drawAnswer?.(<span className="answered-question__words">{answer}</span>, secret ? '' : answer)
                ?? <Answer text={answer} secret={secret} at={at} />}
            </div>
          )}
        </Fragment>
      ))}
      {passed && <span className="said-by" data-testid="question-passed">{t('waiting.closed')}</span>}
    </div>
  );
}

function Asked({ text }: { text: string }) {
  const menu = useBubbleMenu(text, useQuoting(text));
  return (
    <div className="message-agent">
      <div className="said-line">
        <div className="message-agent-content answered-question__words bubble-touch" data-testid="question-asked" {...menu.bubble}>{text}</div>
      </div>
      {menu.menu}
    </div>
  );
}

/** 카드로 한 답 — 친 말과 같은 말풍선. 이미 에이전트가 받은 답이라 고치기가 없다. */
function Answer({ text, secret, at }: { text: string; secret: boolean; at?: number }) {
  const [copied, copy] = useCopy();
  const mine = secret ? '' : text;
  const menu = useBubbleMenu(mine, useQuoting(mine));
  const label = copied ? t('chat.copied') : t('chat.copy');
  return (
    <div className="message-user">
      <div className="said-line said-line--mine">
        <div className="message-user-bubble bubble-touch" data-testid="question-answer" {...menu.bubble}><p>{text}</p></div>
        <div className="said-side">
          {!secret && (
            <div className="message-user-actions">
              <button type="button" className={cx('message-copy-btn', copied && 'is-copied')} title={label} aria-label={label} onClick={() => copy(text)}>
                <Icon name={copied ? 'check' : 'copy'} />
              </button>
            </div>
          )}
          <SaidAt at={at} />
        </div>
      </div>
      {menu.menu}
    </div>
  );
}
