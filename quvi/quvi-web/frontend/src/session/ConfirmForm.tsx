// 확인 카드의 form 칸 — 서버가 사람에게 묻는 form(MCP form elicitation)을 그 틀대로 그린다. 어느 서버의 것인지 모른다: 칸의 이름·제목·
// 보기·기본값은 서버가 쓴 그대로다. 값은 승인과 함께 결정 요청으로만 가고, 서버(quring)가 같은 틀로 다시 따진다.
import type { ReactNode } from 'react';
import { ChoicePicks, type ChoiceButton } from '../components/ChoiceList';
import { wasOf } from '../components/ChangeTable';
import { FormGroup } from '../components/FormGroup';
import { t } from '../i18n';
import { linkifyCard } from './chat/linkify';
import type { ConfirmationChange, ConfirmationField, ConfirmationForm } from './types';

export type FormValue = string | number | boolean;
export type FormValues = Record<string, string | boolean>;

/** 칸마다 처음 값 — 서버가 채워 둔 기본값, 없으면 빈 값. */
export function formStart(form: ConfirmationForm): FormValues {
  return Object.fromEntries(Object.entries(form.properties).map(([name, f]) => [name,
    f.type === 'boolean' ? f.default === true : f.default === undefined ? '' : String(f.default)]));
}

/** 칸이 받는 보기 — `oneOf` 의 `const`(제목과 함께) 또는 `enum`(`enumNames` 와 함께). 없으면 빈 목록(아무 글이나). */
export function choicesOf(f: ConfirmationField): { value: string; label: string }[] {
  if (f.oneOf) return f.oneOf.map((o) => ({ value: o.const, label: o.title || o.const }));
  if (f.enum) return f.enum.map((v, i) => ({ value: v, label: f.enumNames?.[i] || v }));
  return [];
}

function fits(f: ConfirmationField, raw: string | boolean): boolean {
  if (f.type === 'boolean') return true;
  const text = String(raw).trim();
  if (f.type === 'number' || f.type === 'integer') {
    const n = Number(text);
    return text !== '' && Number.isFinite(n) && (f.type === 'number' || Number.isInteger(n))
      && (f.minimum === undefined || n >= f.minimum) && (f.maximum === undefined || n <= f.maximum);
  }
  if (f.maxLength !== undefined && text.length > f.maxLength) return false;
  if (f.minLength !== undefined && text.length < f.minLength) return false;
  const choices = choicesOf(f);
  if (choices.length > 0 && !choices.some((c) => c.value === text)) return false;
  if (f.pattern) {
    try {
      return new RegExp(f.pattern, 'u').test(text);
    } catch {
      return true;
    }
  }
  return true;
}

/** 이보다 많은 보기는 버튼으로 늘어놓으면 카드가 화면을 넘는다 — 목록 상자로 둔다. */
const BUTTONS_MAX = 6;

/** 보기를 목록 상자 대신 늘어놓는 칸인가. 다른 창이 여러 칸을 함께 채우는 form(`x-quring-picker`)은 값의 모음이라 상자 그대로 둔다. */
function laidOut(form: ConfirmationForm, f: ConfirmationField): boolean {
  const n = choicesOf(f).length;
  return f.type !== 'boolean' && n > 0 && n <= BUTTONS_MAX
    && !Object.values(form.properties).some((other) => other['x-quring-picker'] !== undefined);
}

/** 누르는 것이 곧 답인 칸의 이름 — 고르는 칸이 그것 하나이고 꼭 골라야 할 때만. 아니면 고른 뒤 [실행]을 누른다. */
export function answeringField(form: ConfirmationForm): string | undefined {
  const picks = Object.entries(form.properties).filter(([, f]) => f.type !== 'boolean' && choicesOf(f).length > 0);
  if (picks.length !== 1) return undefined;
  const [name, f] = picks[0];
  return form.required?.includes(name) && laidOut(form, f) ? name : undefined;
}

/** 버튼의 이름과 설명 — 서버가 설명을 따로 주지 않았으면 제목의 첫 「 — 」 뒤가 설명이다. */
export function buttonsOf(f: ConfirmationField): (ChoiceButton & { title: string })[] {
  return choicesOf(f).map(({ value, label }, i) => {
    const option = f.oneOf?.[i];
    const cut = option?.description ? -1 : label.indexOf(' — ');
    return {
      value,
      title: cut > 0 ? label.slice(0, cut) : label,
      meta: cut > 0 ? label.slice(cut + 3) : option?.description,
      danger: option?.['x-quring-danger'] === true,
      suggested: f.default !== undefined && String(f.default) === value,
    };
  });
}

/** 칸의 설명 — 서버가 쓴 글이라 카드의 글처럼 주소가 링크로 선다. */
export const hintOf = (f: ConfirmationField): ReactNode => f.description && linkifyCard(f.description);

function missing(form: ConfirmationForm, name: string, raw: string | boolean | undefined): 'empty' | 'misfit' | undefined {
  if (raw === undefined || (typeof raw === 'string' && raw.trim() === '')) return form.required?.includes(name) ? 'empty' : undefined;
  return fits(form.properties[name], raw) ? undefined : 'misfit';
}

/** 답을 막는 칸들 — 꼭 채울 칸이 비었거나 값이 틀에 맞지 않는 것, form 의 순서대로. */
export function blockingFields(form: ConfirmationForm, values: FormValues): string[] {
  return Object.keys(form.properties).filter((name) => missing(form, name, values[name]) !== undefined);
}

export const fieldId = (id: string, name: string) => `${id}-form-${name}`;

/**
 * 승인이 보낼 값 — 틀에 맞으면 칸 이름 → 값(빈 선택 칸은 뺀다), 꼭 채울 칸이 비었거나 칸 하나라도 틀에 맞지 않으면 null.
 */
export function formAnswer(form: ConfirmationForm, values: FormValues): Record<string, FormValue> | null {
  const out: Record<string, FormValue> = {};
  for (const [name, f] of Object.entries(form.properties)) {
    const raw = values[name];
    if (missing(form, name, raw) !== undefined) return null;
    if (raw === undefined || (typeof raw === 'string' && raw.trim() === '')) continue;
    out[name] = f.type === 'boolean' ? raw === true : f.type === 'string' ? String(raw).trim() : Number(String(raw).trim());
  }
  return out;
}

/** 변경 목록에서 사람이 고칠 수 있는 항목들의 틀 — 수와 보기는 비워 둘 수 없고, 글은 비우는 것도 값이다. */
export function editForm(changes: ConfirmationChange[]): ConfirmationForm {
  const editable = changes.flatMap((ch) => (ch.edit ? [{ ...ch, edit: ch.edit }] : []));
  return {
    properties: Object.fromEntries(editable.map((ch) => [ch.target, { ...ch.edit, description: t('confirm.edit.now', { value: wasOf(ch) }) }])),
    required: editable.filter((ch) => ch.edit.type === 'number' || ch.edit.type === 'integer' || choicesOf(ch.edit).length > 0).map((ch) => ch.target),
  };
}

/** 처음 값에서 사람이 바꾼 것만 — 받을 수 없는 값이 있으면 null. 글은 친 그대로 보낸다. */
export function editAnswer(form: ConfirmationForm, values: FormValues): Record<string, FormValue> | null {
  if (blockingFields(form, values).length > 0) return null;
  const start = formStart(form);
  return Object.fromEntries(Object.entries(values).filter(([name, raw]) => raw !== start[name]).map(([name, raw]) => {
    const { type } = form.properties[name];
    return [name, type === 'number' || type === 'integer' ? Number(raw) : raw];
  }));
}

/** form 의 칸들 — 보기가 있는 칸은 고르는 칸, 참거짓은 체크, 그 밖은 한 줄 입력, 처음 값이 여러 줄이면 여러 줄 입력이다. */
export function ConfirmFormFields({ id, form, values, onChange, extra, except, told }: {
  id: string;
  form: ConfirmationForm;
  values: FormValues;
  onChange: (name: string, value: string | boolean) => void;
  /** 칸 아래에 더 서는 것 — 없으면 아무것도 없다. */
  extra?: (field: ConfirmationField) => ReactNode;
  /** 여기서 그리지 않는 칸 — 카드가 버튼으로 세우는 칸. */
  except?: string;
  /** 답을 막는 칸마다 왜인지 말한다. */
  told?: boolean;
}) {
  return (
    <div className="cv-confirm-form" data-testid={`confirm-form-${id}`}>
      {Object.entries(form.properties).filter(([name]) => name !== except).map(([name, f]) => {
        const inputId = fieldId(id, name);
        const required = form.required?.includes(name) ?? false;
        const choices = choicesOf(f);
        const value = values[name];
        const picks = laidOut(form, f);
        const wrong = told ? missing(form, name, value) : undefined;
        let control;
        if (f.type === 'boolean') {
          control = (
            <input id={inputId} type="checkbox" checked={value === true} data-testid={`confirm-field-${name}`}
              onChange={(e) => onChange(name, e.target.checked)} />
          );
        } else if (picks) {
          control = (
            <ChoicePicks aria-label={f.title || name} value={value ? [String(value)] : []} options={buttonsOf(f)}
              onChange={([picked]) => onChange(name, picked ?? '')} />
          );
        } else if (choices.length > 0) {
          control = (
            <select id={inputId} value={String(value ?? '')} required={required} data-testid={`confirm-field-${name}`}
              onChange={(e) => onChange(name, e.target.value)}>
              {!choices.some((c) => c.value === value) && <option value="" />}
              {choices.map((c) => <option key={c.value} value={c.value}>{c.label}</option>)}
            </select>
          );
        } else if (typeof f.default === 'string' && f.default.includes('\n')) {
          control = (
            <textarea id={inputId} data-voice-writes="card" rows={Math.min(12, f.default.split('\n').length + 1)} value={String(value ?? '')} maxLength={f.maxLength}
              required={required} data-testid={`confirm-field-${name}`} onChange={(e) => onChange(name, e.target.value)} />
          );
        } else {
          control = (
            <input id={inputId} type={f.type === 'string' ? 'text' : 'number'} data-voice-writes={f.type === 'string' ? 'card' : undefined} autoComplete="off" value={String(value ?? '')}
              maxLength={f.maxLength} required={required} data-testid={`confirm-field-${name}`}
              onChange={(e) => onChange(name, e.target.value)} />
          );
        }
        return (
          <FormGroup key={name} label={f.title || name} htmlFor={picks ? undefined : inputId} required={required} hint={hintOf(f)}
            error={wrong && t(wrong === 'empty' ? 'confirm.field.empty' : 'confirm.field.misfit')}>
            {control}
            {extra?.(f)}
          </FormGroup>
        );
      })}
    </div>
  );
}
