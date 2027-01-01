import { useId, useRef } from 'react';
import { FormGroup } from '../components/FormGroup';
import { Icon } from '../components/Icon';
import { InfoTip } from '../components/InfoTip';
import { Pill } from '../components/Pill';
import { ResizeHandle } from '../components/ResizeHandle';
import { Segmented } from '../components/Segmented';
import { t, type StringKey } from '../i18n';
import { CustomContextError, type Item, type Kind } from './api';

/** What the editor holds — the same four values on every write door (own, another person's, the organization's). */
export interface Draft {
  kind: Kind;
  name: string;
  description: string;
  body: string;
}

export const emptyDraft = (kind: Kind = 'MEMORY'): Draft => ({ kind, name: '', description: '', body: '' });

export const draftOf = (item: Item): Draft => ({
  kind: item.kind, name: item.name, description: item.description ?? '', body: item.body ?? '',
});

export const sameDraft = (a: Draft, b: Draft) =>
  a.kind === b.kind && a.name === b.name && a.description === b.description && a.body === b.body;

export function KindPill({ kind }: { kind: Kind }) {
  return kind === 'SKILL'
    ? <Pill tone="indigo">{t('customContext.kind.skill')}</Pill>
    : <Pill tone="blue">{t('customContext.kind.memory')}</Pill>;
}

const ERRORS: Record<string, StringKey> = {
  'auth.forbidden': 'customContext.error.forbidden',
  'customContext.nameTaken': 'customContext.error.nameTaken',
  'customContext.nameRequired': 'customContext.error.nameRequired',
  'customContext.nameTooLong': 'customContext.error.nameTooLong',
  'customContext.bodyRequired': 'customContext.error.bodyRequired',
  'customContext.bodyTooLong': 'customContext.error.bodyTooLong',
  'customContext.conditionRequired': 'customContext.error.conditionRequired',
  'customContext.conditionTooLong': 'customContext.error.conditionTooLong',
  'customContext.productSkillName': 'customContext.error.productSkillName',
  'customContext.personalContextOff': 'customContext.error.personalContextOff',
  'customContext.changeStale': 'customContext.error.changeStale',
  'customContext.notPending': 'customContext.error.notPending',
  'customContext.ownItems': 'customContext.error.ownItems',
  'customContext.personNotFound': 'customContext.error.personNotFound',
  'customContext.notFound': 'customContext.error.notFound',
  'customContext.invalidFile': 'customContext.error.invalidFile',
  'customContext.groupNotFound': 'customContext.error.groupNotFound',
};

/** The words for a refusal — a code the screen knows in the person's language, otherwise what the server wrote. */
export function reasonOf(e: unknown): string {
  if (e instanceof CustomContextError && ERRORS[e.code]) return t(ERRORS[e.code]);
  return e instanceof Error ? e.message : String(e);
}

const PREVIEW_CHARS = 200;

/** What was written, on one line: line breaks and the marks a markdown line starts with say nothing there. */
export function previewOf(body: string | undefined): string {
  return (body ?? '').replace(/^\s*(?:#{1,6}|[-*+>])\s+/gm, '').replace(/\s+/g, ' ').trim().slice(0, PREVIEW_CHARS);
}

/** A skill's application condition — a memory has none, and without one the chip says so. */
export function ConditionChip({ item }: { item: { kind: Kind; description?: string } }) {
  if (item.kind !== 'SKILL') return null;
  return (
    <span className="mc-condition">
      <Icon name="filter" />
      <span className="mc-condition__text">{item.description || t('myContext.noCondition')}</span>
    </span>
  );
}

interface FieldsProps {
  value: Draft;
  onChange: (next: Draft) => void;
  /**
   * An item that exists: its kind is set at creation (ACC-C2), and the owner's own screen does not rename — the name is the key the
   * activation decision finds it by. Both are only read then, the name in the window's title.
   */
  existing: boolean;
}

/**
 * The fields of one item: when it applies (memory and skill differ only by what the description says), name, the skill's condition
 * and the body. Caps and required values are the server's (ACC-C1).
 */
export function ItemFields({ value, onChange, existing }: FieldsProps) {
  const id = useId();
  const body = useRef<HTMLTextAreaElement>(null);
  const set = (patch: Partial<Draft>) => onChange({ ...value, ...patch });
  const skill = value.kind === 'SKILL';
  return (
    <>
      {existing ? (
        <dl className="mc-fixed">
          <dt>{t('myContext.when.label')}</dt>
          <dd>{skill ? t('myContext.conditional') : t('myContext.always')}</dd>
        </dl>
      ) : (
        <>
          <FormGroup hint={skill ? t('myContext.conditional.desc') : t('myContext.always.desc')}>
            <Segmented className="mc-kind" aria-label={t('myContext.when.label')} value={value.kind} onChange={(kind) => set({ kind })}
              options={[
                { value: 'MEMORY', label: t('myContext.always'), testId: 'cc-kind-memory' },
                { value: 'SKILL', label: t('myContext.conditional'), testId: 'cc-kind-skill' },
              ]} />
          </FormGroup>
          <FormGroup label={t('myContext.name')} htmlFor={`${id}-name`}>
            <input id={`${id}-name`} value={value.name} data-testid="cc-name" autoFocus
              placeholder={t('myContext.name.placeholder')} onChange={(e) => set({ name: e.target.value })} />
          </FormGroup>
        </>
      )}
      {/* skill 의 적용 조건. memory 에는 없다 — 조건 없이 실리는 것이 memory 의 정의다. */}
      {skill && (
        <FormGroup label={t('myContext.condition')} htmlFor={`${id}-condition`} labelExtra={<InfoTip text={t('myContext.condition.hint')} />}>
          <input id={`${id}-condition`} value={value.description} data-testid="cc-condition"
            placeholder={t('myContext.condition.placeholder')} onChange={(e) => set({ description: e.target.value })} />
        </FormGroup>
      )}
      {/* 사람이 쓰는 글이라 코드 편집기가 아니라 글 칸이다 — markdown 은 쓴 그대로 저장되고, Tab 이 칸을 빠져나간다. */}
      <FormGroup label={t('myContext.body')} htmlFor={`${id}-body`}>
        <textarea ref={body} id={`${id}-body`} className="mc-body" value={value.body} data-testid="cc-body"
          onChange={(e) => set({ body: e.target.value })} />
        <ResizeHandle target={body} />
      </FormGroup>
    </>
  );
}
