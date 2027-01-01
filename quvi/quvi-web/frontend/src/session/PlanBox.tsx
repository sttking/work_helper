import { t } from '../i18n';
import { cx } from '../components/cx';
import { Icon } from '../components/Icon';
import type { PlanEntry } from './types';
import './plan-box.css';

const STATUS_TEXT = {
  completed: 'plan.status.completed',
  in_progress: 'plan.status.inProgress',
  pending: 'plan.status.pending',
} as const;

/**
 * 턴의 할 일 — 끝난 것은 체크에 흐린 글, 하는 중인 것은 도는 표시, 남은 것은 점선 원이다. 같은 id 로 다시 오면 줄이 바뀌므로 늘 마지막 판만 보인다.
 */
export function PlanBox({ plan }: { plan: PlanEntry }) {
  const todos = plan.todos ?? [];
  const done = todos.filter((todo) => todo.status === 'completed').length;
  return (
    <div className="message-agent" data-testid={`plan-${plan.id}`}>
      <div className="cv-progress cv-plan">
        <div className="cv-plan-head">
          <span className="accordion-label">{t('plan.title')}</span>
          <span className="accordion-time">{t('plan.progress', { done, total: todos.length })}</span>
        </div>
        <ol className="node-container cv-plan-list">
          {todos.map((todo, i) => {
            const status = todo.status in STATUS_TEXT ? (todo.status as keyof typeof STATUS_TEXT) : 'pending';
            return (
              <li key={i} className="node-item" data-status={status}>
                <span className={cx('node-mark', status === 'in_progress' && 'spinner')} role="img" aria-label={t(STATUS_TEXT[status])}>
                  {status === 'completed' && <Icon name="check" />}
                </span>
                <span className="node-summary-text">{todo.content}</span>
              </li>
            );
          })}
        </ol>
      </div>
    </div>
  );
}
