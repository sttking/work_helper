// web_quvi shared-js/confirm-dialog.js 의 PromptDialog 가운데 작업 공간이 쓰는 것 — 이름 하나를 받는 창. 저장(`save`)을 창 안에서
// 돌려 끝나야 닫고, 서버가 거절하거나 사람이 승인하지 않으면 그 사유를 창에 띄운 채 친 값을 든다(다시 고쳐 누른다).
// 늦게 오는 초안(`suggest`)은 사람이 손대지 않은 빈 칸에만 채운다.
import { t } from '../../i18n';
import { notify } from './store';

export interface NamePromptOptions {
  title: string;
  confirmLabel: string;
  placeholder?: string;
  value?: string;
  /** 늦게 오는 초안 — 사람이 손대지 않은 빈 칸에만 채운다. */
  suggest?: Promise<string> | null;
  /**
   * 창 안에서 돌리는 저장. 던지면 그 message 를 창에 띄우고 닫지 않는다. `false`(사람이 쓰기를 승인하지 않았다)면 저장하지 않았다고
   * 창에 띄우고 닫지 않는다. `undefined` 면 바뀐 것이 없어 그냥 닫는다.
   */
  save?: (value: string) => Promise<unknown> | unknown;
}

interface Prompting extends NamePromptOptions {
  prompt: string;
  text: string;
  touched: boolean;
  error: string;
  /** `error` 의 종류 — 사람이 스스로 승인하지 않은 것은 실패가 아니라 `warning` 이다. */
  errorTone: 'error' | 'warning';
  saving: boolean;
  resolve: (value: string | null) => void;
}

export const NamePrompt = {
  current: null as Prompting | null,

  /** @return 저장한(또는 확정한) 이름. 창을 취소해 아무것도 쓰지 않았으면 null */
  show(prompt: string, opts: NamePromptOptions): Promise<string | null> {
    this.current?.resolve(null);
    return new Promise((resolve) => {
      const current: Prompting = { ...opts, prompt, text: opts.value ?? '', touched: false, error: '', errorTone: 'error',
        saving: false, resolve };
      this.current = current;
      opts.suggest?.then((value) => {
        if (this.current !== current || current.touched || current.text || !value) return;
        current.text = value;
        notify();
      }, () => {});
      notify();
    });
  },

  type(text: string): void {
    if (!this.current) return;
    this.current.text = text;
    this.current.touched = true;
    this.current.error = '';
    notify();
  },

  cancel(): void {
    const current = this.current;
    if (!current || current.saving) return;
    this.current = null;
    notify();
    current.resolve(null);
  },

  async confirm(): Promise<void> {
    const current = this.current;
    if (!current || current.saving) return;
    const value = current.text.trim();
    if (!value) return;
    if (!current.save) {
      this.finish(current, value);
      return;
    }
    current.saving = true;
    current.error = '';
    notify();
    try {
      const outcome = await current.save(value);
      if (outcome === false) this.keep(current, t('screenAsk.notSaved'), 'warning');
      else this.finish(current, value);
    } catch (error) {
      this.keep(current, error instanceof Error ? error.message : String(error), 'error');
    }
  },

  /** 저장되지 않았다 — 친 값을 든 채 사유를 띄운다. */
  keep(current: Prompting, reason: string, tone: Prompting['errorTone']): void {
    current.saving = false;
    current.error = reason;
    current.errorTone = tone;
    notify();
  },

  finish(current: Prompting, value: string | null): void {
    if (this.current === current) this.current = null;
    notify();
    current.resolve(value);
  },

  reset(): void {
    this.current = null;
  },
};
