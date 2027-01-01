import { Fragment, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Icon } from '../../components/Icon';
import { t, type StringKey } from '../../i18n';
import { useChoices } from '../../screen/choices';
import type { Effort, OfferedModels } from '../../settings/api';
import { offeredModels, type Orchestrator, type SandboxChoices } from '../api';

// web_quvi chat-js/chat/model-picker.js — 작성란의 칩이 답할 것과 생각 수준(Effort Preset)을 고른다. 「언어모델」 묶음은 배포가 등록한
// 모델 가운데 내게 열린 것이다(Group 이 좁힌 뒤). 고른 모델과 생각 수준은 이 대화의 값이다. Claude Code·Codex 의 대화에는 등록 모델이
// 서지 않는다 — 모델은 대화에서 말로 정하고, 칩은 정한 이름을 보이고 「기본」(배포의 설정)으로 되돌린다.

/** Effort Preset — 고정 네 단계. 순서가 곧 메뉴의 차례다. */
export const EFFORTS: Effort[] = ['none', 'low', 'medium', 'high'];

let lastOffered: OfferedModels = { models: [] };

/** 내게 열린 모델 — 다시 읽는 동안은 방금 본 것이다. 읽지 못했으면 빈 목록이라 모델 묶음이 서지 않는다. */
export function useOfferedModels(): OfferedModels {
  const [offered, setOffered] = useState<OfferedModels>(lastOffered);
  useEffect(() => {
    let live = true;
    offeredModels().then((o) => { lastOffered = o; if (live) setOffered(o); }, () => undefined);
    return () => {
      live = false;
    };
  }, []);
  return offered;
}

export type ModelChoice = { effort: Effort | null } | { model: string | null } | { sandbox: string | null };

export interface ModelProps {
  /** 이 대화에서 고른 단계 — null 이면 「기본」. */
  effort: Effort | null;
  /** 내 계정의 기본 단계 — 「기본」이 가리키는 단계를 곁에 적는다. */
  accountDefault: Effort | null;
  /** 내게 열린 모델. 둘 이상일 때만 모델 묶음이 선다. */
  offered?: OfferedModels;
  /** 이 대화에서 고른 모델 — null 이면 「기본」(내 계정의 기본, 없으면 배포의 기본). */
  model?: string | null;
  /** 이 대화의 샌드박스 프로필 — 고를 것이 있을 때만 「샌드박스」 묶음이 선다. 이름을 열쇠로 고른다(null 이면 배포의 기본 이미지). */
  sandbox?: SandboxChoices | null;
  /** 대화를 돌리는 것. 없으면 자체 루프다. */
  orchestrator?: Orchestrator;
  onChoose: (choice: ModelChoice) => void;
  disabled?: boolean;
}

export interface Item {
  key: string;
  testId?: string;
  title: string;
  hint?: string;
  checked: boolean;
  run: () => void;
}

/** 하나를 고르는 묶음 — 제목과 줄들. */
export interface ItemGroup {
  key: string;
  heading: string;
  items: Item[];
}

/**
 * 작성란 칩 하나가 여는 메뉴 — 칩 위(자리가 모자라면 넓은 쪽)에 열고, 바깥 누름·Esc·창 크기 바뀜에 닫힌다. 모델 칩과 Universe 칩이 같이
 * 쓴다.
 */
export function useChipMenu() {
  const button = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);
  const [place, setPlace] = useState<{ left: number; top: number; maxHeight?: number } | null>(null);

  useEffect(() => {
    if (!open) return;
    const outside = (e: PointerEvent) => {
      if (!menu.current?.contains(e.target as Node) && !button.current?.contains(e.target as Node)) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') setOpen(false); };
    const close = () => setOpen(false);
    document.addEventListener('pointerdown', outside, true);
    document.addEventListener('keydown', onKey, true);
    window.addEventListener('blur', close);
    window.addEventListener('resize', close);
    return () => {
      document.removeEventListener('pointerdown', outside, true);
      document.removeEventListener('keydown', onKey, true);
      window.removeEventListener('blur', close);
      window.removeEventListener('resize', close);
    };
  }, [open]);

  // 오른쪽 끝을 칩에 맞추고 칩 위로 연다. 빈 대화에서는 작성란이 화면 가운데라 위아래 어느 쪽에도 다 안 들어갈 수 있다 — 그때는
  // 넓은 쪽으로 열고 메뉴 안에서 스크롤한다. 안 그러면 아래 묶음(생각 수준)이 화면 밖으로 잘린다.
  useLayoutEffect(() => {
    if (!open || !menu.current || !button.current) return;
    const rect = button.current.getBoundingClientRect();
    const menuRect = menu.current.getBoundingClientRect();
    const left = Math.max(4, Math.min(rect.right - menuRect.width, window.innerWidth - menuRect.width - 4));
    const roomAbove = rect.top - 10;
    const roomBelow = window.innerHeight - rect.bottom - 10;
    const opensAbove = roomAbove >= menuRect.height || roomAbove >= roomBelow;
    const height = Math.min(menuRect.height, opensAbove ? roomAbove : roomBelow);
    setPlace({ left, top: opensAbove ? rect.top - 6 - height : rect.bottom + 6, maxHeight: height < menuRect.height ? height : undefined });
    menu.current.querySelector<HTMLElement>('.ctx-menu-item:not(:disabled)')?.focus();
  }, [open]);

  return {
    button,
    menu,
    open,
    toggle: () => { setPlace(null); setOpen((o) => !o); },
    close: () => { setOpen(false); setPlace(null); },
    style: place ? { left: place.left, top: place.top, maxHeight: place.maxHeight } : { visibility: 'hidden' as const, left: 0, top: 0 },
  };
}

/** 답할 모델·생각 수준·샌드박스로 고를 것과 지금 고른 것 — 칩의 메뉴와 폰의 선택 창(AnswerPicker)이 같이 쓴다. */
export function modelChoices({ effort, accountDefault, offered, model = null, sandbox = null, orchestrator, onChoose }: ModelProps) {
  const effortName = (level: Effort) => t(`chat.input.model.effort.${level}` as StringKey);
  const own = orchestrator === 'claude' || orchestrator === 'codex';
  const models = own ? [] : offered?.models ?? [];
  const named = own ? model : null;
  const pickModels = own ? named !== null : models.length > 1;
  // Claude Code 에는 「생각 안 함」이 없다. 계정의 기본 단계는 자체 루프의 것이다.
  const levels = orchestrator === 'claude' ? EFFORTS.filter((level) => level !== 'none') : EFFORTS;
  const defaultModel = models.find((m) => m.id === (offered?.mine ?? offered?.defaultModelId));
  // 고른 모델이 닫혔으면 「기본」이 답한다(서버도 그렇게 돈다) — 칩도 그것을 적는다.
  const chosenModel = models.find((m) => m.id === model) ?? null;
  const answering = chosenModel ?? defaultModel;
  const name = named ?? (answering ? answering.name : t('chat.input.model.model.default'));
  const withEffort = (what: string) => (effort ? t('chat.input.model.withEffort', { name: what, effort: effortName(effort) }) : what);

  const modelItems: Item[] = [
    {
      key: 'model-default',
      title: t('chat.input.model.model.default'),
      hint: own ? t('chat.input.model.default.setting')
        : defaultModel ? t(offered?.mine ? 'chat.input.model.model.default.mine' : 'chat.input.model.model.default.deployment', { name: defaultModel.name }) : undefined,
      checked: chosenModel === null && named === null,
      run: () => onChoose({ model: null }),
    },
    ...models.map((m) => ({
      key: `model-${m.id}`, title: m.name, hint: m.provider, checked: m.id === chosenModel?.id, run: () => onChoose({ model: m.id }),
    })),
    ...(named === null ? [] : [{ key: 'model-named', title: named, checked: true, run: () => undefined }]),
  ];
  const effortItems: Item[] = [
    {
      key: 'effort-default',
      title: t('chat.input.model.effort.default'),
      hint: own ? t('chat.input.model.default.setting')
        : accountDefault ? t('chat.input.model.effort.default.mine', { level: effortName(accountDefault) }) : t('chat.input.model.effort.default.hint'),
      checked: effort === null,
      run: () => onChoose({ effort: null }),
    },
    ...levels.map((level) => ({
      key: `effort-${level}`, title: effortName(level), hint: t(`chat.input.model.effort.${level}.hint` as StringKey),
      checked: level === effort, run: () => onChoose({ effort: level }),
    })),
  ];

  const sandboxProfiles = sandbox?.profiles ?? [];
  const sandboxItems: Item[] = [
    {
      key: 'sandbox-default', title: t('chat.input.sandbox.default'), hint: t('chat.input.sandbox.default.hint'),
      checked: !sandbox?.chosen, run: () => onChoose({ sandbox: null }),
    },
    ...sandboxProfiles.map((p) => ({
      key: `sandbox-${p.name}`, title: p.name, hint: p.description || undefined, checked: p.name === sandbox?.chosen,
      run: () => onChoose({ sandbox: p.name }),
    })),
  ];

  const groups: ItemGroup[] = [
    ...(pickModels ? [{ key: 'model', heading: t('chat.input.model.heading.model'), items: modelItems }] : []),
    { key: 'effort', heading: t('chat.input.model.heading.effort'), items: effortItems },
    ...(sandboxProfiles.length > 0 ? [{ key: 'sandbox', heading: t('chat.input.sandbox.heading'), items: sandboxItems }] : []),
  ];
  const answers = named ?? answering?.name ?? null;
  const effortLabel = t('chat.input.model.effortOnly', { effort: effort ? effortName(effort) : t('chat.input.model.effort.default') });
  return {
    /** 답할 모델의 이름 — 이름을 모르면(배포의 설정을 따르면) null. */
    answers,
    withEffort,
    pickModels,
    /** 고를 모델이 없을 때 칩이 적는 것 — 칩은 눌러서 바꿀 수 있는 것을 말한다. */
    effortLabel,
    label: pickModels ? withEffort(name) : effortLabel,
    /** 고를 수 없어 칩에서 빠진 모델의 이름 — 메뉴 끝에 한 줄로 남긴다. */
    fixedModel: pickModels ? null : answers,
    groups,
  };
}

export function ModelPicker(props: ModelProps) {
  const { button, menu, open, toggle, close, style } = useChipMenu();
  const { label, groups, pickModels, fixedModel } = modelChoices(props);
  const what = t(pickModels ? 'chat.input.model.label' : 'chat.input.model.heading.effort');
  useChoices(button, groups);
  return (
    <>
      <button ref={button} type="button" id="questionModelBtn" className="question-model-btn" data-choices="" data-testid="model-chip"
        aria-haspopup="menu" aria-expanded={open} disabled={props.disabled}
        title={t(pickModels ? 'chat.input.model.tip' : 'chat.input.model.tip.effort')} aria-label={what}
        onClick={toggle}>
        <span className="question-model-btn__label" id="questionModelLabel" translate="no">{label}</span>
        <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"
          strokeLinejoin="round" aria-hidden="true"><polyline points="6 15 12 9 18 15" /></svg>
      </button>
      {open && createPortal(
        <div ref={menu} className="ctx-menu question-model-menu" role="menu" aria-label={what} data-testid="model-menu"
          style={style}>
          {groups.map((group, i) => (
            <Fragment key={group.key}>
              {i > 0 && <div className="ctx-menu-sep" />}
              <div className="ctx-menu-heading">{group.heading}</div>
              {group.items.map((item) => <MenuItem key={item.key} item={{ ...item, run: () => { close(); item.run(); } }} />)}
            </Fragment>
          ))}
          {fixedModel && <FixedModel name={fixedModel} />}
        </div>,
        document.body,
      )}
    </>
  );
}

/** 고를 수 없는 모델의 이름 한 줄 — 메뉴와 폰의 선택 창 끝에 선다. */
export function FixedModel({ name }: { name: string }) {
  return <div className="question-model-fixed" translate="no" data-testid="model-fixed">{t('chat.input.model.answers', { name })}</div>;
}

/** 하나를 고르는 묶음의 한 줄. */
export function MenuItem({ item }: { item: Item }) {
  return (
    <button type="button" className={item.checked ? 'ctx-menu-item is-checked' : 'ctx-menu-item'} role="menuitemradio"
      aria-checked={item.checked} translate="no" data-testid={item.testId ?? `model-item-${item.key}`} onClick={item.run}>
      <span className="ctx-menu-icon ctx-menu-check"><Icon name="check" /></span>
      <span className="ctx-menu-item-body">
        <span>{item.title}</span>
        {item.hint && <span className="ctx-menu-item-hint">{item.hint}</span>}
      </span>
    </button>
  );
}
