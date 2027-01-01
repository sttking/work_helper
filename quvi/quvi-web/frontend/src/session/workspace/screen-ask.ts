// 쓰는 화면 도구의 물음 — quvi-data 가 쓰기 전에 사람에게 묻는 것(elicitation)을 지금 보는 사람에게 보이고 그 사람의 답을 돌려준다.
// 화면의 클릭(저장·삭제·공유 단추)은 승인이 아니다: 그 클릭은 도구를 부를 뿐이고, 쓰이는 것은 이 물음에 [승인] 했을 때뿐이다.
// 물음의 글은 quvi-data 가 그 사람의 언어로 쓴 것 그대로다 — 이 화면이 고쳐 쓰지 않는다.
import { t } from '../../i18n';
import { DataError, screenAnswer, screenCall, type ScreenAnswer, type ScreenArguments, type ScreenOutcome, type ScreenPending } from './data-api';
import { notify } from './store';

export const APPROVE = 'approve';
export const DECLINE = 'decline';

interface Asking {
  pending: ScreenPending;
  resolve: (answer: ScreenAnswer) => void;
}

export const ScreenAsk = {
  current: null as Asking | null,

  /** 물음 하나를 띄우고 사람이 답할 때까지 기다린다. 앞의 물음이 떠 있으면 그것은 닫은 것(cancel)이 된다. */
  ask(pending: ScreenPending): Promise<ScreenAnswer> {
    this.current?.resolve({ action: 'cancel' });
    return new Promise((resolve) => {
      this.current = { pending, resolve };
      notify();
    });
  },

  /** 사람의 답 — 물음의 창이 부른다. */
  answer(answer: ScreenAnswer): void {
    const asking = this.current;
    this.current = null;
    notify();
    asking?.resolve(answer);
  },

  reset(): void {
    this.current = null;
  },
};

/**
 * 쓰는 화면 도구를 부른다 — quvi-data 가 물으면 그 물음을 사람에게 보이고 그 답을 보낸다. 다시 물으면(답이 빠졌다) 다시 보인다.
 *
 * @return 사람이 승인해 쓰였으면 도구의 결과, 거절했거나 창을 닫았으면 null(아무것도 쓰이지 않았다)
 * @throws DataError quvi-data 의 거절 — `message` 가 그 글이다. 지난 물음은 그 사람의 언어로 쓴 글이다
 */
export async function screenWrite<T>(sessionId: string, tool: string, args: ScreenArguments, workflowId?: string):
  Promise<T | null> {
  return answerPending<T>(sessionId, tool, args, await screenCall<T>(sessionId, tool, args, workflowId), workflowId);
}

/**
 * 이미 부른 호출의 물음에 사람이 답하게 한다 — 물음이 없으면 쓰이지 않은 것이라 null 이다(읽기의 결과는 부른 쪽이 이미 갖고 있다).
 *
 * @param first 그 호출의 첫 답
 * @return 사람이 승인해 쓰였으면 도구의 결과, 거절했거나 창을 닫았으면 null
 */
export async function answerPending<T>(sessionId: string, tool: string, args: ScreenArguments, first: ScreenOutcome<T>,
  workflowId?: string): Promise<T | null> {
  let outcome = first;
  let approved = false;
  while (outcome.pending) {
    const answer = await ScreenAsk.ask(outcome.pending);
    approved = answer.action === 'accept' && answer.content?.choice === APPROVE;
    try {
      outcome = await screenAnswer<T>(sessionId, tool, args, outcome.pending, answer, workflowId);
    } catch (error) {
      if (error instanceof DataError && error.code === 'confirmation.expired') {
        throw new DataError(error.code, t('screenAsk.expired'));
      }
      throw error;
    }
  }
  return approved ? (outcome.result ?? null) : null;
}
