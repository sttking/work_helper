import { useEffect, useId, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { Alert } from '../components/Alert';
import { Button } from '../components/Button';
import { confirmDialog } from '../components/ConfirmDialog';
import { cx } from '../components/cx';
import { Icon, type IconName } from '../components/Icon';
import { Loading, LoadFailed } from '../components/Loading';
import { Menu } from '../components/Menu';
import { Modal } from '../components/Modal';
import { showAlert } from '../components/Toast';
import { Toggle } from '../components/Toggle';
import { t, type StringKey } from '../i18n';
import { formatDateTime, useTimePrefs } from '../time';
import * as api from './api';
import { ConditionChip, draftOf, emptyDraft, ItemFields, previewOf, reasonOf, sameDraft, type Draft } from './items';
import { Commits, SharedItems } from './MyContextReadOnly';
import './custom-context.css';

/** Filled in for a person who has written nothing; saved only when they press save. */
const EXAMPLES: { name: StringKey; desc: StringKey; body: StringKey }[] = [
  { name: 'myContext.example.numbers', desc: 'myContext.example.numbers.desc', body: 'myContext.example.numbers.body' },
  { name: 'myContext.example.tone', desc: 'myContext.example.tone.desc', body: 'myContext.example.tone.body' },
  { name: 'myContext.example.terms', desc: 'myContext.example.terms.desc', body: 'myContext.example.terms.body' },
];

/** What the window shows: one's own items, or a place opened from under them. An item being written stands over either. */
type Place = 'list' | 'commits' | 'organization' | `group:${string}`;

// `data-focus-key` of the controls the focus is put on; an item's is its id and a place's its own name.
const BACK = 'back';
const ADD = 'add';
const SAVE = 'save';

interface Editing {
  /** The item it changes; null for a new one. */
  item: api.Item | null;
  draft: Draft;
  baseline: Draft;
}

/** Asks before dropping what was written; false keeps editing. */
async function mayDiscard(editing: Editing | null): Promise<boolean> {
  if (editing === null || sameDraft(editing.draft, editing.baseline)) return true;
  return confirmDialog(t('customContext.discard.message'),
    { danger: true, confirmLabel: t('customContext.discard.confirm'), cancelLabel: t('customContext.discard.keep') });
}

/**
 * 내 컨텍스트 — web_quvi chat 의 my-context 창을 옮겼다. 이 사람이 자기 턴에 늘 실릴 말을 직접 쓰는 자리이고, 소유자는 인증된 사람이다.
 * 상한·필수값·소유 판정은 전부 서버가 한다 — 여기서 다시 재면 같은 규칙이 두 벌이 된다.
 *
 * 쓰는 화면과 나머지 자리는 목록을 갈아 끼우고, 머리줄의 뒤로가 목록으로 돌아온다.
 *
 * ⛔ 조직의 것은 여기서 고치지 않는다(Memory·Skill 화면이 Approval Request 로). 이 사람의 턴에 실리는 글이라 읽기 전용으로 보인다.
 */
export function MyContextModal({ onClose }: { onClose: () => void }) {
  const time = useTimePrefs();
  const [data, setData] = useState<api.Overview | null>(null);
  const [error, setError] = useState('');
  const [commits, setCommits] = useState<api.Commit[] | null>(null);
  const [commitsError, setCommitsError] = useState('');
  const [allCommits, setAllCommits] = useState(false);
  const [place, setPlace] = useState<Place>('list');
  const [editing, setEditing] = useState<Editing | null>(null);
  const [focus, setFocus] = useState<{ key: string } | null>(null);
  const root = useRef<HTMLDivElement>(null);
  const [saveError, setSaveError] = useState('');
  const [busy, setBusy] = useState(false);

  const loadCommits = () => api.listCommits().then((c) => { setCommits(c); setCommitsError(''); },
    (e: unknown) => { setCommits([]); setCommitsError(t('myContext.commitsFailed', { reason: reasonOf(e) })); });
  // 고치고 지운 뒤에도 커밋을 다시 읽는다 — agent 가 그 사이 고쳤으면 커밋이 늘어 있다.
  const load = () => Promise.all([
    api.overview().then((o) => { setData(o); setError(''); },
      (e: unknown) => setError(t('myContext.loadFailed', { reason: reasonOf(e) }))),
    loadCommits(),
  ]);
  useEffect(() => {
    void load();
  }, []); // eslint-disable-line react-hooks/exhaustive-deps -- 열 때마다 다시 읽는다: 그 사이 설정이 바뀌었을 수 있다

  // What was pressed goes away with the view it stood in. Focus left on nothing takes no Esc, so it is always put somewhere in the window.
  useEffect(() => {
    if (focus === null) return;
    const dialog = root.current?.closest<HTMLElement>('[role="dialog"]');
    if (!dialog) return;
    if (focus.key !== SAVE) dialog.querySelector('.modal__body')?.scrollTo?.(0, 0);
    const at = [...dialog.querySelectorAll<HTMLElement>('[data-focus-key]')].find((n) => n.dataset.focusKey === focus.key);
    (at ?? dialog).focus();
  }, [focus]);

  async function close() {
    if (!await mayDiscard(editing)) return;
    onClose();
    // 창 안의 쓰기는 서버에만 간다 — 입력창 아래 줄은 닫힐 때 다시 읽는다.
    api.myContextChanged();
  }

  function edit(item: api.Item | null, draft: Draft = item ? draftOf(item) : emptyDraft()) {
    setSaveError('');
    setEditing({ item, draft, baseline: draft });
    // A new one starts in its name field (autoFocus).
    if (item !== null) setFocus({ key: BACK });
  }

  function open(next: Place) {
    setPlace(next);
    setFocus({ key: BACK });
  }

  async function back() {
    if (editing === null) {
      setPlace('list');
      setFocus({ key: place });
      return;
    }
    if (!await mayDiscard(editing)) return;
    setEditing(null);
    setFocus({ key: editing.item?.id ?? ADD });
  }

  async function save() {
    if (editing === null) return;
    const { item, draft } = editing;
    setBusy(true);
    setSaveError('');
    try {
      let off: string[] = [];
      let id = item?.id;
      if (item === null) {
        const made = await api.createPersonal({
          kind: draft.kind, name: draft.name, description: draft.kind === 'SKILL' ? draft.description : undefined, body: draft.body,
        });
        off = made.turnedOff ?? [];
        id = made.item?.id;
      } else {
        await api.editPersonal(item.id, draft.kind === 'SKILL' ? draft.description : undefined, draft.body);
      }
      // 개인 memory 는 켜진 채 태어나 쓰던 memory 를 끈다 — 무엇이 꺼졌는지 말한다.
      showAlert(off.length ? t('myContext.savedOthersOff', { names: off.join(', ') }) : t('myContext.saved'), 'info');
      // The list comes back already holding what was saved.
      await load();
      setEditing(null);
      setFocus({ key: id ?? ADD });
    } catch (e) {
      setSaveError(t('myContext.saveFailed', { reason: reasonOf(e) }));
      // The button was held while saving, which drops its focus.
      setFocus({ key: SAVE });
    } finally {
      setBusy(false);
    }
  }

  async function setOn(item: api.Item, on: boolean) {
    try {
      const r = await api.setPersonalOn(item.id, on);
      const off = r.turnedOff ?? [];
      if (off.length) showAlert(t('myContext.turnedOnOthersOff', { names: off.join(', ') }), 'info');
    } catch (e) {
      showAlert(t('myContext.toggleFailed', { reason: reasonOf(e) }), 'error');
    }
    // 실패해도 다시 읽는다 — 켠 모양만 남으면 켜진 것으로 읽힌다.
    await load();
  }

  async function loadHere(item: api.Item) {
    try {
      const off = (await api.loadHere(item.id)).turnedOff ?? [];
      showAlert(off.length ? t('myContext.loadHereOthersOff', { names: off.join(', ') }) : t('myContext.loadHereDone'), 'info');
    } catch (e) {
      showAlert(t('myContext.loadHereFailed', { reason: reasonOf(e) }), 'error');
    }
    await load();
  }

  /** 화면의 삭제는 커밋을 남기지 않아 되돌릴 자리가 없을 수 있다 — 먼저 묻는다. */
  async function remove(item: api.Item) {
    const ok = await confirmDialog(t('myContext.deleteConfirm', { name: item.name }),
      { title: t('myContext.delete'), danger: true, confirmLabel: t('myContext.delete') });
    if (!ok) return;
    try {
      await api.deletePersonal(item.id);
      await load();
      setEditing(null);
      setFocus({ key: ADD });
    } catch (e) {
      showAlert(t('myContext.deleteFailed', { reason: reasonOf(e) }), 'error');
    }
  }

  async function commit() {
    try {
      const r = await api.commitNow();
      showAlert(r.commit ? t('myContext.committed', { n: r.commit.id }) : t('myContext.commitUnchanged'), 'info');
      await loadCommits();
    } catch (e) {
      showAlert(t('myContext.commitFailed', { reason: reasonOf(e) }), 'error');
    }
  }

  /** 그 시점 전체로 돌아간다 — 그 뒤에 만든 것은 지워지므로 묻는다. 지금 상태는 먼저 커밋되어 다시 돌아올 수 있다. */
  async function revert(c: api.Commit) {
    const ok = await confirmDialog(t('myContext.revertConfirm', { n: c.id }),
      { title: t('myContext.revert'), confirmLabel: t('myContext.revert') });
    if (!ok) return;
    try {
      const r = await api.restoreCommit(c.id);
      showAlert(r.commit ? t('myContext.reverted', { n: c.id }) : t('myContext.revertUnchanged'), 'info');
      await load();
      setPlace('list');
      setFocus({ key: 'commits' });
    } catch (e) {
      showAlert(t('myContext.revertFailed', { reason: reasonOf(e) }), 'error');
    }
  }

  const enabled = data?.personalEnabled === true;
  const items = data?.personal ?? [];
  const notLoading = new Map((data?.notLoading ?? []).map((n) => [n.id, n]));
  // 꺼진 조직 항목은 아무에게도 실리지 않는다 — 실리는 것만 보인다.
  const organization = (data?.organization ?? []).filter((i) => i.on);
  // 내 Group 의 것도 켜진 것만. 공유 항목을 쓰거나 결정하는 사람에게 오는 목록은 모든 Group 의 것이라 "내게 실린다" 고 말할 수 없다 —
  // 그 사람은 Memory·Skill 화면의 Group 탭에서 본다.
  const groups = data === null || data.canWriteOrganization || data.canApprove ? []
    : data.groups.map((g) => ({ ...g, items: g.items.filter((i) => i.on) }));
  const group = groups.find((g) => place === `group:${g.groupId}`);

  const section = (kind: api.Kind, title: string, note: string) => {
    const mine = items.filter((i) => i.kind === kind);
    return mine.length > 0 && (
      <ItemSection title={title} note={note}>
        {mine.map((item) => (
          <ItemRow key={item.id} item={item} miss={notLoading.get(item.id)?.missing} loads={data?.personalLoads === true}
            onEdit={() => edit(item)} onRemove={() => void remove(item)} onLoadHere={() => void loadHere(item)}
            onToggle={(on) => void setOn(item, on)} />
        ))}
      </ItemSection>
    );
  };

  const list = data !== null && (
    <>
      <p className="mc-lead">{t('myContext.lead')}</p>
      {/* 닫힌 배포 — 등록이 거절되는 창이라 그 사실과 까닭을 먼저 말한다. 이미 있는 것은 그대로 보이고 지울 수 있다. */}
      {!enabled && <Alert tone="warning" compact data-testid="my-context-closed">{t('myContext.closed')}</Alert>}
      {section('MEMORY', t('myContext.always'), t('myContext.always.note'))}
      {section('SKILL', t('myContext.conditional'), t('myContext.conditional.note'))}
      {items.length === 0 && !enabled && <p className="mc-none">{t('myContext.empty')}</p>}
      {items.length === 0 && enabled && (
        <div className="mc-start">
          <span className="mc-start__mark"><Icon name="sparkle" /></span>
          <h3 className="mc-start__title">{t('myContext.start')}</h3>
          <p className="mc-start__desc">{t('myContext.start.desc')}</p>
          <ul className="mc-list mc-start__examples">
            {EXAMPLES.map((x) => (
              <li key={x.name}>
                <button type="button" className="mc-example" onClick={() => edit(null, { ...emptyDraft(), name: t(x.name), body: t(x.body) })}>
                  <span className="mc-item__name">{t(x.name)}</span>
                  <span className="mc-item__body">{t(x.desc)}</span>
                </button>
              </li>
            ))}
          </ul>
        </div>
      )}
      {enabled && (
        <button type="button" className="mc-add" data-testid="my-context-add" data-focus-key={ADD} onClick={() => edit(null)}>
          <Icon name="plus" />
          {items.length === 0 ? t('myContext.addBlank') : t('myContext.add')}
        </button>
      )}
      <ul className="mc-rows">
        <PlaceRow icon="lock" at="organization" title={t('myContext.organization')} desc={t('myContext.organization.brief')}
          count={organization.length} onOpen={open} />
        {groups.map((g) => (
          <PlaceRow key={g.groupId} icon="lock" at={`group:${g.groupId}`} title={t('myContext.group', { name: g.name })}
            desc={t('myContext.group.brief')} count={g.items.length} onOpen={open} />
        ))}
        <PlaceRow icon="clock" at="commits" title={t('myContext.commit')} count={commits === null || commitsError ? undefined : commits.length}
          failed={commitsError !== ''} onOpen={open}
          desc={commitsError ? t('myContext.commit.failed') : commits === null ? '' : commits.length === 0 ? t('myContext.noCommits')
            : t('myContext.commit.last', { at: formatDateTime(commits[0].at, time) })} />
      </ul>
    </>
  );

  let title = t('myContext.title');
  let body: ReactNode = list;
  if (editing !== null) {
    title = editing.item?.name ?? t('myContext.add');
    body = (
      <div className="form" data-testid="my-context-editor">
        <ItemFields value={editing.draft} existing={editing.item !== null} onChange={(draft) => setEditing({ ...editing, draft })} />
      </div>
    );
  } else if (place === 'commits') {
    title = t('myContext.commit');
    body = <Commits commits={commits} error={commitsError} all={allCommits} onAll={() => setAllCommits(true)}
      onCommit={() => void commit()} onRevert={(c) => void revert(c)} />;
  } else if (place === 'organization') {
    title = t('myContext.organization');
    body = <SharedItems lead={t('myContext.organization.desc')} items={organization} empty={t('myContext.organizationEmpty')} />;
  } else if (group !== undefined) {
    title = t('myContext.group', { name: group.name });
    body = <SharedItems lead={t('myContext.group.desc')} items={group.items} empty={t('myContext.groupEmpty')} />;
  }
  const inside = editing !== null || body !== list;

  return (
    <Modal open scroll className="mc-window" onClose={() => void close()} data-testid="my-context"
      title={!inside ? title : (
        <span className="mc-title">
          <Button variant="ghost" size="sm" square aria-label={t('myContext.back')} data-tooltip={t('myContext.back')} data-tooltip-pos="bottom"
            data-focus-key={BACK} data-testid="my-context-back" disabled={busy} onClick={() => void back()}>
            <Icon name="chevronLeft" />
          </Button>
          <span className="mc-title__text">{title}</span>
        </span>
      )}
      {...(editing !== null && {
        message: saveError,
        footerLeft: editing.item !== null && (
          <Button variant="ghost" size="sm" className="mc-delete" disabled={busy} onClick={() => void remove(editing.item!)}>
            {t('myContext.delete')}
          </Button>
        ),
        footer: (
          <>
            <Button variant="ghost" size="sm" disabled={busy} onClick={() => void back()}>{t('customContext.cancel')}</Button>
            <Button variant="primary" size="sm" className="mc-save" busy={busy} data-focus-key={SAVE} data-testid="my-context-save"
              onClick={() => void save()}>
              {t('customContext.save')}
            </Button>
          </>
        ),
      })}>
      <div className="mc" ref={root}>
        {error && <LoadFailed detail={error} />}
        {data === null && !error && <Loading />}
        {body}
      </div>
    </Modal>
  );
}

function ItemSection({ title, note, children }: { title: string; note: string; children: ReactNode }) {
  const id = useId();
  return (
    <section className="mc-section" aria-labelledby={id}>
      <div className="mc-section__head">
        <h3 className="mc-section__title" id={id}>{title}</h3>
        <span className="mc-section__note">{note}</span>
      </div>
      <ul className="mc-list">{children}</ul>
    </section>
  );
}

interface ItemRowProps {
  item: api.Item;
  /** Why an item that is on does not load; undefined when nothing stands in its way. */
  miss?: string;
  /** Whether this person's items load at all in this deployment. */
  loads: boolean;
  onEdit: () => void;
  onRemove: () => void;
  onLoadHere: () => void;
  onToggle: (on: boolean) => void;
}

/** One item of the person's own. Its text is the button that opens it; the switch and the menu stand beside that button, not in it. */
function ItemRow({ item, miss, loads, onEdit, onRemove, onLoadHere, onToggle }: ItemRowProps) {
  const id = useId();
  return (
    // Tinted only while it really loads — on but not loading must not look as if it worked.
    <li className={cx('mc-item', item.on && loads && miss === undefined && 'mc-item--on', !item.on && 'mc-item--off')}
      data-testid={`my-context-item-${item.id}`}>
      <button type="button" className="mc-item__open" aria-labelledby={`${id}-name`} aria-describedby={`${id}-text`} data-focus-key={item.id}
        onClick={onEdit}>
        <span className="mc-item__name" id={`${id}-name`} title={item.name}>{item.name}</span>
        <span className="mc-item__text" id={`${id}-text`}>
          <ConditionChip item={item} />
          <span className="mc-item__body">{previewOf(item.body)}</span>
        </span>
      </button>
      <Toggle checked={item.on} aria-label={item.name} onChange={onToggle} />
      <Menu icon="more" label={t('myContext.more', { name: item.name })} items={[
        { label: t('myContext.edit'), onSelect: onEdit },
        { label: t('myContext.delete'), onSelect: onRemove, danger: true },
      ]} />
      {miss !== undefined && (
        <div className="mc-item__warn">
          <span>{t(miss === 'PLACEMENT' ? 'myContext.notLoading.placement' : 'myContext.notLoading.productSkillName')}</span>
          {miss === 'PLACEMENT' && <Button variant="dark" size="sm" onClick={onLoadHere}>{t('myContext.loadHere')}</Button>}
        </div>
      )}
    </li>
  );
}

function PlaceRow({ icon, at, title, desc, count, failed, onOpen }: {
  icon: IconName; at: Place; title: string; desc: string; count?: number; failed?: boolean; onOpen: (at: Place) => void;
}) {
  return (
    <li>
      <button type="button" className="mc-row mc-row--open" data-focus-key={at} data-testid={`my-context-open-${at}`} onClick={() => onOpen(at)}>
        <Icon name={icon} className="mc-row__icon" />
        <span className="mc-row__text">
          <span className="mc-row__title">{title}</span>
          <span className={cx('mc-row__desc', failed && 'mc-row__desc--failed')}>{desc}</span>
        </span>
        {count !== undefined && <span className="mc-row__count">{t('myContext.count', { n: count })}</span>}
        <Icon name="chevronRight" className="mc-row__icon" />
      </button>
    </li>
  );
}
