import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import { fetchAppPage, type ListedApp } from '../apps';
import { useHoldsUnsent } from '../desktop/unsent';
import { AdminFilters, AdminFilterSearch } from '../components/AdminFilters';
import { AdminTable, AdminTableEmpty, Clip } from '../components/AdminTable';
import { Alert } from '../components/Alert';
import { AppIcon, SkillIcon } from '../components/AppIcon';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { ChoiceList } from '../components/ChoiceList';
import { CodePreview } from '../components/CodePreview';
import { confirmDialog } from '../components/ConfirmDialog';
import { EmptyState } from '../components/EmptyState';
import { FormGroup } from '../components/FormGroup';
import { InfoTip } from '../components/InfoTip';
import { KvList } from '../components/KvList';
import { LinkButton } from '../components/LinkButton';
import { Loading, LoadFailed } from '../components/Loading';
import { useTopLoading } from '../components/topLoading';
import { Person } from '../components/Person';
import { Pill } from '../components/Pill';
import { StatusBadge, type StatusTone } from '../components/StatusBadge';
import { Tabs, tabPanelProps } from '../components/Tabs';
import { showAlert } from '../components/Toast';
import { Toggle } from '../components/Toggle';
import { Upload } from '../components/Upload';
import { t, type StringKey } from '../i18n';
import { leaveHeld } from '../shell/router';
import { formatDateTime, formatTimestamp, useTimePrefs } from '../time';
import * as api from './api';
import './market.css';

const REQUIREMENTS_MAX = 1024;

// 서버의 거절 이름 → 화면의 말. 모르는 이름은 서버의 문장 그대로 보인다.
const REFUSAL: Record<string, StringKey> = {
  'market.stale': 'market.error.stale',
  'market.nameTaken': 'market.error.nameTaken',
  'market.nameClash': 'market.error.nameClash',
  'market.alreadyUp': 'market.error.alreadyUp',
  'market.noSuchApp': 'market.error.noSuchApp',
  'market.personalContextOff': 'market.error.personalContextOff',
  'market.unchanged': 'market.error.unchanged',
  'market.noOffer': 'market.error.noOffer',
  'market.maintainerHere': 'market.error.maintainerHere',
  'market.noSuchPerson': 'market.error.noSuchPerson',
  'market.conflict': 'market.error.conflict',
  'market.noManifest': 'market.error.noManifest',
  'market.appNeeds': 'market.error.appNeeds',
  'market.requirementsTooLong': 'market.error.requirementsTooLong',
  'auth.forbidden': 'market.error.forbidden',
};

export function refusalText(e: unknown): string {
  if (e instanceof api.MarketError) {
    const key = REFUSAL[e.code];
    return key ? t(key) : e.message;
  }
  return e instanceof Error ? e.message : String(e);
}

interface Props {
  /** The signed-in person's account id — whose pick, offer and proposals the screen marks. */
  me?: string;
  /** A picked app's address word: the console opens its screen. */
  onOpenApp: (alias: string) => void;
  /** A pick changed the person's app list. */
  onAppsChanged: () => void;
}

type View = { kind: 'list' } | { kind: 'item'; id: string } | { kind: 'put-up' };

/**
 * 마켓 — 앱과 Skill 두 탭. 탭마다 올라 있는 것을 카드로 보이고, 누르면 그 항목의 쪽(구독·revision·수정 제안·사용·관리)이 그 자리에
 * 열린다. 올리기는 탭마다 따로다. 판정은 모두 서버의 답이고, 화면은 그 답과 거절의 말을 그린다.
 */
export function Market({ me, onOpenApp, onAppsChanged }: Props) {
  const [tab, setTab] = useState<api.Kind>('APP');
  const [view, setView] = useState<View>({ kind: 'list' });
  const [data, setData] = useState<api.Overview | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  const [query, setQuery] = useState('');

  const reload = useCallback(() => {
    api.overview().then((o) => { setData(o); setFailed(null); }, (e: unknown) => setFailed(refusalText(e)));
  }, []);
  useEffect(reload, [reload]);

  // 쓰기의 답은 그 항목의 새 모습이다 — 목록에 얹고, 앱 탭이면 사이드바의 앱 목록도 다시 읽는다.
  const changed = useCallback((item?: api.Item) => {
    if (item) setData((d) => d && { ...d, items: d.items.some((i) => i.id === item.id) ? d.items.map((i) => (i.id === item.id ? item : i)) : [...d.items, item] });
    reload();
    if (!item || item.kind === 'APP') onAppsChanged();
  }, [reload, onAppsChanged]);

  const inTab = useMemo(() => (data?.items ?? []).filter((i) => i.kind === tab), [data, tab]);
  useTopLoading(data === null && failed === null, failed !== null);
  const shown = useMemo(() => {
    const q = query.trim().toLowerCase();
    return inTab.filter((i) => q === '' || i.name.toLowerCase().includes(q) || (i.latest.title ?? '').toLowerCase().includes(q));
  }, [inTab, query]);
  const opened = view.kind === 'item' ? data?.items.find((i) => i.id === view.id) : undefined;

  const switchTab = (next: api.Kind) => {
    leaveHeld(() => {
      setTab(next);
      setView({ kind: 'list' });
    });
  };
  const back = () => { leaveHeld(() => setView({ kind: 'list' })); };

  return (
    <div className="mk" role="region" aria-label={t('market.title')}>
      <Tabs idPrefix="mk" sm head headClassName="mk-head" value={tab} onChange={switchTab} aria-label={t('market.title')}
        tabs={[
          { id: 'APP', label: t('market.tab.app'), count: data ? data.items.filter((i) => i.kind === 'APP').length : undefined, testId: 'market-tab-app' },
          { id: 'SKILL', label: t('market.tab.skill'), count: data ? data.items.filter((i) => i.kind === 'SKILL').length : undefined, testId: 'market-tab-skill' },
        ]}
        actions={<><InfoTip text={t('market.hint')} />{view.kind === 'list' && (
          <Button className="mk-head__put-up" variant="primary" size="sm" data-testid="market-put-up" onClick={() => setView({ kind: 'put-up' })}>
            {t(tab === 'APP' ? 'market.putUp.app' : 'market.putUp.skill')}
          </Button>
        )}</>} />
      <div {...tabPanelProps('mk', tab)} className="mk-panel">
        {failed !== null && <LoadFailed detail={failed} />}
        {failed === null && data === null && <Loading />}
        {data && view.kind === 'list' && (
          <>
            <AdminFilters count={shown.length}>
              <AdminFilterSearch placeholder={t('market.find')} value={query} onChange={(e) => setQuery(e.target.value)} />
            </AdminFilters>
            {tab === 'SKILL' && !data.skillsOpen && <Alert tone="warning" compact>{t('market.skill.off')}</Alert>}
            <div className="mk-grid">
              {shown.map((i) => <ItemCard key={i.id} item={i} onOpen={() => setView({ kind: 'item', id: i.id })} />)}
            </div>
            {shown.length === 0 && (
              <EmptyState><p>{inTab.length === 0 ? t(tab === 'APP' ? 'market.empty.app' : 'market.empty.skill') : t('market.noMatch')}</p></EmptyState>
            )}
          </>
        )}
        {data && view.kind === 'put-up' && (
          tab === 'APP'
            ? <PutUpApp onBack={back} onDone={(item) => { changed(item); setView({ kind: 'item', id: item.id }); }} />
            : <PutUpSkill own={data.ownSkills} open={data.skillsOpen} onBack={back}
                onDone={(item) => { changed(item); setView({ kind: 'item', id: item.id }); }} />
        )}
        {data && view.kind === 'item' && opened && (
          <ItemPage key={opened.id} item={opened} me={me} admin={data.adminOf.includes(opened.kind)} skillsOpen={data.skillsOpen}
            onBack={back} onChanged={changed}
            onTakenDown={() => { changed(); setView({ kind: 'list' }); }} onOpenApp={onOpenApp} />
        )}
        {data && view.kind === 'item' && !opened && <EmptyState><p>{t('market.gone')}</p></EmptyState>}
      </div>
    </div>
  );
}

function ItemCard({ item, onOpen }: { item: api.Item; onOpen: () => void }) {
  const title = item.kind === 'APP' ? item.latest.title ?? item.name : item.name;
  return (
    <button type="button" className="card mk-card" data-looks="" data-testid={`market-${item.id}`} onClick={onOpen}>
      {item.kind === 'APP' ? <AppIcon icon={item.latest.icon} name={title} size="lg" /> : <SkillIcon size="lg" />}
      <span className="mk-name">{title}</span>
      {item.kind === 'APP' && <CodePreview>{item.name}</CodePreview>}
      <span className="mk-meta">
        <Person userId={item.maintainer.id} name={item.maintainer.name} />
        {' · '}{t('market.card.picks', { n: item.picks })}
      </span>
      {item.mine && (
        <StatusBadge tone={item.mine.hidden ? 'warning' : 'success'}>
          {t(item.mine.hidden ? 'market.pick.hidden' : 'market.pick.mine')}
        </StatusBadge>
      )}
    </button>
  );
}

// ===== 올리기 =====

function Requirements({ value, onChange, id }: { value: string; onChange: (v: string) => void; id: string }) {
  return (
    <FormGroup label={t('market.requirements')} htmlFor={id} labelExtra={<InfoTip text={t('market.requirements.hint')} />}
      error={[...value].length > REQUIREMENTS_MAX ? t('market.error.requirementsTooLong') : undefined}>
      <textarea id={id} rows={3} value={value} onChange={(e) => onChange(e.target.value)} />
    </FormGroup>
  );
}

const OWN_APPS_PAGE = 20;
const FIND_DEBOUNCE_MS = 250;

// 앱의 공유와 달리 올리기는 Data Endpoint 를 함께 열지 않는다 — 올리는 사람이 누르기 전에 알아야 한다.
const readsData = (app: ListedApp) => (app.dataEndpoints?.length ?? 0) > 0
  || Object.values(app.tools ?? {}).some((names) => names.some((n) => n === 'ReadDataEndpoint' || n === 'CallDataEndpoint' || n.startsWith('ep_')));

/** 올릴 앱은 내 앱에서 고르고, QUVI 밖에서 만든 앱만 컴퓨터의 폴더로 올린다. */
function PutUpApp({ onBack, onDone }: { onBack: () => void; onDone: (item: api.Item) => void }) {
  const [from, setFrom] = useState<'mine' | 'folder'>('mine');
  const [own, setOwn] = useState<{ items: ListedApp[]; total: number; q: string } | null>(null);
  const [ownFailed, setOwnFailed] = useState<string | null>(null);
  const [word, setWord] = useState('');
  const [q, setQ] = useState('');
  const [page, setPage] = useState(1);
  const [first, setFirst] = useState<string | null>(null);
  const [chosen, setChosen] = useState<string | null>(null);
  const [app, setApp] = useState<api.AppBody | null>(null);
  const [requirements, setRequirements] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const prefs = useTimePrefs();
  useHoldsUnsent(app !== null || chosen !== first || requirements.trim() !== '', true);

  useEffect(() => {
    const timer = window.setTimeout(() => { setQ(word.trim()); setPage(1); }, FIND_DEBOUNCE_MS);
    return () => window.clearTimeout(timer);
  }, [word]);
  useEffect(() => {
    let live = true;
    fetchAppPage({ group: 'mine', order: 'changed', q, page, size: OWN_APPS_PAGE }).then((p) => {
      if (!live) return;
      setOwnFailed(null);
      setOwn((o) => ({ items: page === 1 || !o ? p.items : [...o.items, ...p.items.filter((i) => !o.items.some((x) => x.id === i.id))], total: p.total, q }));
      // 처음 연 목록에서만 맨 위(가장 최근에 바뀐 것)를 골라 둔다 — 찾는 동안 고른 것이 저절로 바뀌지 않는다.
      if (q === '' && page === 1 && p.items.length > 0) {
        setFirst((f) => f ?? p.items[0].id);
        setChosen((c) => c ?? p.items[0].id);
      }
    }, (e: unknown) => { if (live) setOwnFailed(refusalText(e)); });
    return () => { live = false; };
  }, [q, page]);

  const read = (files: File[]) => {
    setError(null);
    api.appFromFolder(files).then(setApp, (e: unknown) => { setApp(null); setError(refusalText(e)); });
  };
  const turnTo = (next: 'mine' | 'folder') => {
    setFrom(next);
    setApp(null);
    setError(null);
  };
  // 찾기에 걸리지 않아 화면에 없는 앱은 고른 것이 아니다 — 보이지 않는 것을 올리지 않는다.
  const picked = own?.items.find((i) => i.id === chosen);
  const submit = () => {
    const sending = from === 'folder' ? app && api.putUpApp(app, requirements) : picked && api.putUpOwnApp(picked.id, requirements);
    if (!sending) return;
    setError(null);
    setBusy(true);
    sending.then(onDone, (e: unknown) => setError(refusalText(e))).finally(() => setBusy(false));
  };
  const changedAt = (i: ListedApp) => {
    const ms = i.changedAt ? Date.parse(i.changedAt) : NaN;
    return Number.isNaN(ms) ? undefined
      : <time dateTime={i.changedAt ?? undefined} title={formatDateTime(ms, prefs)}>{t('apps.list.changedAt', { time: formatTimestamp(ms, prefs) })}</time>;
  };

  return (
    <div className="mk-page" data-testid="market-put-up-app">
      <Button variant="ghost" size="sm" data-looks="" onClick={onBack}>{t('market.back')}</Button>
      <Alert tone="warning" compact>{t('market.putUp.app.warning')}</Alert>
      {from === 'mine' ? (
        <>
          <FormGroup label={t('market.putUp.app.which')} htmlFor="mk-put-up-app-find">
            <input id="mk-put-up-app-find" type="search" placeholder={t('market.putUp.app.find')} value={word} onChange={(e) => setWord(e.target.value)} />
          </FormGroup>
          {ownFailed !== null && <LoadFailed detail={ownFailed} />}
          {ownFailed === null && own === null && <Loading />}
          {ownFailed === null && own !== null && (own.items.length === 0
            ? <EmptyState><p>{t(own.q === '' ? 'market.putUp.app.none' : 'market.noMatch')}</p></EmptyState>
            : (
              <ChoiceList framed aria-label={t('market.putUp.app.which')} value={picked?.id ?? null} onChange={setChosen}
                options={own.items.map((i) => ({ value: i.id, title: i.name, meta: changedAt(i), testId: `market-own-${i.id}` }))} />
            ))}
          {ownFailed === null && own !== null && own.items.length < own.total && (
            <Button variant="dark" size="sm" onClick={() => setPage((p) => p + 1)}>{t('part.showMore')}</Button>
          )}
          <p className="settings-hint">
            {t('market.putUp.app.outside')}{' '}
            <LinkButton data-testid="market-put-up-from-folder" onClick={() => turnTo('folder')}>{t('market.putUp.app.fromFolder')}</LinkButton>
          </p>
          {picked && readsData(picked) && <Alert tone="warning" compact>{t('market.putUp.app.data')}</Alert>}
        </>
      ) : (
        <>
          <Upload directory title={t('market.putUp.app.folder')} subtitle={t('market.putUp.app.folderHint')} onFiles={read} />
          {app && (
            <KvList items={[
              { label: t('market.name'), value: <CodePreview>{app.id || '—'}</CodePreview> },
              { label: t('market.title.app'), value: app.name || '—' },
              { label: t('market.files'), value: String(Object.keys(app.files).length) },
            ]} />
          )}
          <p className="settings-hint"><LinkButton onClick={() => (app ? leaveHeld(() => turnTo('mine')) : turnTo('mine'))}>{t('market.putUp.app.fromMine')}</LinkButton></p>
        </>
      )}
      <Requirements id="mk-put-up-app-req" value={requirements} onChange={setRequirements} />
      {error && <Alert tone="error" compact>{error}</Alert>}
      <div className="mk-actions">
        <Button variant="primary" busy={busy} disabled={(from === 'folder' ? !app : !picked) || [...requirements].length > REQUIREMENTS_MAX}
          onClick={submit} data-testid="market-put-up-submit">{t('market.putUp.submit')}</Button>
      </div>
    </div>
  );
}

function PutUpSkill({ own, open, onBack, onDone }: { own: api.OwnSkill[]; open: boolean; onBack: () => void; onDone: (item: api.Item) => void }) {
  const [chosen, setChosen] = useState(own[0]?.id ?? '');
  const [requirements, setRequirements] = useState('');
  useHoldsUnsent(chosen !== (own[0]?.id ?? '') || requirements.trim() !== '', true);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const submit = async () => {
    const name = own.find((s) => s.id === chosen)?.name ?? '';
    if (!(await confirmDialog(t('market.putUp.skill.confirm', { name }), { confirmLabel: t('market.putUp.submit') }))) return;
    setBusy(true);
    api.putUpSkill(chosen, requirements).then(onDone, (e: unknown) => setError(refusalText(e))).finally(() => setBusy(false));
  };

  return (
    <div className="mk-page" data-testid="market-put-up-skill">
      <Button variant="ghost" size="sm" data-looks="" onClick={onBack}>{t('market.back')}</Button>
      {!open && <Alert tone="warning" compact>{t('market.skill.off')}</Alert>}
      <Alert tone="warning" compact>{t('market.putUp.skill.warning')}</Alert>
      {own.length === 0
        ? <EmptyState><p>{t('market.putUp.skill.none')}</p></EmptyState>
        : (
          <FormGroup label={t('market.putUp.skill.which')} htmlFor="mk-put-up-skill">
            <select id="mk-put-up-skill" value={chosen} onChange={(e) => setChosen(e.target.value)}>
              {own.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            </select>
          </FormGroup>
        )}
      <Requirements id="mk-put-up-skill-req" value={requirements} onChange={setRequirements} />
      {error && <Alert tone="error" compact>{error}</Alert>}
      <div className="mk-actions">
        <Button variant="primary" busy={busy} disabled={!open || chosen === '' || [...requirements].length > REQUIREMENTS_MAX}
          onClick={() => void submit()} data-testid="market-put-up-submit">{t('market.putUp.submit')}</Button>
      </div>
    </div>
  );
}

// ===== 항목 하나 =====

type Section = 'content' | 'revisions' | 'proposals' | 'uses' | 'keep';

interface ItemProps {
  item: api.Item;
  me?: string;
  admin: boolean;
  skillsOpen: boolean;
  onBack: () => void;
  onChanged: (item?: api.Item) => void;
  onTakenDown: () => void;
  onOpenApp: (alias: string) => void;
}

function ItemPage({ item, me, admin, skillsOpen, onBack, onChanged, onTakenDown, onOpenApp }: ItemProps) {
  const prefs = useTimePrefs();
  const [section, setSection] = useState<Section>('content');
  const maintainer = me !== undefined && item.maintainer.id === me;
  const offeredToMe = me !== undefined && item.offeredTo?.id === me;
  const title = item.kind === 'APP' ? item.latest.title ?? item.name : item.name;

  // 쓰기 하나 — 답을 얹고, 거절은 토스트로 말한다.
  const act = (work: () => Promise<api.Item | void>, done?: string) => {
    work().then((next) => {
      if (done) showAlert(done, 'success');
      onChanged(next ?? undefined);
    }, (e: unknown) => showAlert(refusalText(e), 'error'));
  };

  const sections: { id: Section; label: ReactNode; count?: number }[] = [
    { id: 'content', label: t('market.section.content') },
    { id: 'revisions', label: t('market.section.revisions'), count: item.latest.number },
    { id: 'proposals', label: t('market.section.proposals'), count: item.openProposals },
    { id: 'uses', label: t('market.section.uses'), count: item.uses.length },
  ];
  if (maintainer || admin) sections.push({ id: 'keep', label: t('market.section.keep') });

  return (
    <div className="mk-page" data-testid="market-item">
      <div className="mk-page__head">
        <Button variant="ghost" size="sm" data-looks="" onClick={onBack}>{t('market.back')}</Button>
        {item.kind === 'APP' ? <AppIcon icon={item.latest.icon} name={title} /> : <SkillIcon />}
        <strong className="mk-name">{title}</strong>
        <Pill tone={item.kind === 'APP' ? 'blue' : 'purple'}>{t(item.kind === 'APP' ? 'market.tab.app' : 'market.tab.skill')}</Pill>
        <span className="mk-meta">r{item.latest.number}</span>
      </div>

      {offeredToMe && (
        <Alert tone="info" compact>
          <span>{t('market.offer.toYou', { name: item.maintainer.name ?? item.maintainer.id })}</span>
          <span className="mk-actions">
            <Button size="sm" variant="primary" data-testid="market-accept" onClick={() => act(() => api.answer(item.id, true))}>{t('market.offer.accept')}</Button>
            <Button size="sm" onClick={() => act(() => api.answer(item.id, false))}>{t('market.offer.decline')}</Button>
          </span>
        </Alert>
      )}

      <KvList items={[
        ...(item.kind === 'APP' ? [{ label: t('market.name'), value: <CodePreview>{item.name}</CodePreview> }] : []),
        {
          label: t('market.maintainer'),
          value: (
            <span className="mk-inline">
              <Person userId={item.maintainer.id} name={item.maintainer.name} />
              {item.maintainer.left && <StatusBadge tone="warning">{t('market.maintainer.left')}</StatusBadge>}
            </span>
          ),
        },
        ...(item.offeredTo ? [{ label: t('market.offer'), value: <Person userId={item.offeredTo.id} name={item.offeredTo.name} /> }] : []),
        { label: t('market.requirements'), value: item.requirements ?? '—' },
        { label: t('market.picks'), value: String(item.picks) },
        {
          label: t('market.latest'),
          value: `r${item.latest.number}${item.latest.savedAt ? ` · ${formatTimestamp(item.latest.savedAt, prefs)}` : ''}${item.latest.note ? ` · ${item.latest.note}` : ''}`,
        },
      ]} />

      <PickCard item={item} skillsOpen={skillsOpen} act={act} onOpenApp={onOpenApp} />

      <Tabs idPrefix="mk-item" sm value={section} onChange={(next) => { if (next !== section) leaveHeld(() => setSection(next)); }} tabs={sections.map((s) => ({ ...s, testId: `market-section-${s.id}` }))} />
      <div {...tabPanelProps('mk-item', section)}>
        {section === 'content' && <ContentSection item={item} maintainer={maintainer} act={act} />}
        {section === 'revisions' && <RevisionsSection item={item} maintainer={maintainer} act={act} />}
        {section === 'proposals' && <ProposalsSection item={item} me={me} maintainer={maintainer} act={act} />}
        {section === 'uses' && <UsesSection item={item} />}
        {section === 'keep' && <KeepSection item={item} maintainer={maintainer} admin={admin} act={act} onTakenDown={onTakenDown} />}
      </div>
    </div>
  );
}

type Act = (work: () => Promise<api.Item | void>, done?: string) => void;

function PickCard({ item, skillsOpen, act, onOpenApp }: { item: api.Item; skillsOpen: boolean; act: Act; onOpenApp: (alias: string) => void }) {
  const [alias, setAlias] = useState('');
  const mine = item.mine;
  const closed = item.kind === 'SKILL' && !skillsOpen;

  if (!mine) {
    return (
      <Card title={t('market.pick.title')}>
        {closed && <Alert tone="warning" compact>{t('market.skill.off')}</Alert>}
        <p className="settings-hint">{t('market.pick.usesShown')}</p>
        <div className="mk-inline">
          <input className="settings-input" aria-label={t('market.pick.alias')} placeholder={item.name} value={alias}
            onChange={(e) => setAlias(e.target.value)} disabled={closed} />
          <InfoTip text={t('market.pick.aliasHint')} />
          <Button variant="primary" size="sm" disabled={closed} data-testid="market-pick"
            onClick={() => act(() => api.pick(item.id, item.latest.number, alias.trim() || undefined))}>
            {t('market.pick.do', { n: item.latest.number })}
          </Button>
        </div>
      </Card>
    );
  }

  const behind = !mine.follows && mine.carried < item.latest.number;
  return (
    <Card title={t('market.pick.title')}>
      {mine.hidden && <Alert tone="warning" compact>{t('market.pick.hiddenWhy')}</Alert>}
      <KvList items={[
        { label: t('market.pick.alias'), value: <CodePreview>{mine.alias}</CodePreview> },
        { label: t('market.pick.carried'), value: `r${mine.carried}` },
      ]} />
      <div className="mk-inline">
        <Toggle checked={mine.follows} label={t('market.pick.follow')} onChange={(on) => act(() => api.follow(item.id, on))} />
        <InfoTip text={t('market.pick.followHint')} />
      </div>
      {mine.follows && <p className="settings-hint">{t('market.pick.followWarning')}</p>}
      <div className="mk-actions">
        {behind && (
          <Button size="sm" data-testid="market-move-on" onClick={() => act(() => api.moveOn(item.id, item.latest.number))}>
            {t('market.pick.moveOn', { n: item.latest.number })}
          </Button>
        )}
        {item.kind === 'APP' && !mine.hidden && (
          <Button size="sm" variant="primary" data-testid="market-open" onClick={() => onOpenApp(mine.alias)}>{t('market.pick.open')}</Button>
        )}
        <Button size="sm" variant="danger" data-testid="market-unpick" onClick={() => act(() => api.unpick(item.id))}>{t('market.pick.takeBack')}</Button>
      </div>
    </Card>
  );
}

/** The latest content, and the editor a save (the maintainer) or a proposal (anyone else) starts from. */
function ContentSection({ item, maintainer, act }: { item: api.Item; maintainer: boolean; act: Act }) {
  const [editing, setEditing] = useState(false);
  const [description, setDescription] = useState(item.latest.description ?? '');
  const [body, setBody] = useState(item.latest.body ?? '');
  const [app, setApp] = useState<api.AppBody | null>(null);
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);
  // 고치는 내용을 읽어 온 revision — 고치는 사이 item 이 새 revision 으로 바뀌어도 이 번호를 보내야 서버가 거절한다.
  const [from, setFrom] = useState(item.latest);
  const base = from.number;
  useHoldsUnsent(editing && (app !== null || note.trim() !== ''
    || description !== (from.description ?? '') || body !== (from.body ?? '')), true);

  const begin = () => {
    if (base !== item.latest.number) {
      setFrom(item.latest);
      setDescription(item.latest.description ?? '');
      setBody(item.latest.body ?? '');
      setApp(null);
      setError(null);
    }
    setEditing(true);
  };
  const submit = () => {
    const content: api.Content = item.kind === 'APP' ? { app: app ?? undefined } : { description, body };
    if (maintainer) {
      act(async () => {
        const next = await api.save(item.id, base, note, content);
        setEditing(false);
        return next;
      }, t('market.saved', { n: base + 1 }));
    } else {
      act(async () => {
        const proposal = await api.propose(item.id, base, note, content);
        setEditing(false);
        showAlert(t('market.proposed', { n: proposal.number }), 'success');
      });
    }
  };
  const readFolder = (files: File[]) => {
    setError(null);
    api.appFromFolder(files).then((a) => {
      if (a.id !== item.name) {
        setApp(null);
        setError(t('market.error.otherApp', { name: item.name }));
      } else setApp(a);
    }, (e: unknown) => { setApp(null); setError(refusalText(e)); });
  };

  return (
    <div className="mk-section">
      {item.kind === 'APP'
        ? <KvList items={[{ label: t('market.title.app'), value: item.latest.title ?? '—' }, { label: t('market.bundle'), value: <CodePreview>{item.latest.bundleHash ?? '—'}</CodePreview> }]} />
        : (
          <>
            <KvList items={[{ label: t('market.skill.condition'), value: item.latest.description ?? '—' }]} />
            <CodePreview block>{item.latest.body ?? ''}</CodePreview>
          </>
        )}
      {!editing && (
        <div className="mk-actions">
          <Button size="sm" data-testid="market-edit" onClick={begin}>
            {t(maintainer ? 'market.edit.save' : 'market.edit.propose', { n: item.latest.number })}
          </Button>
        </div>
      )}
      {editing && (
        <Card title={t(maintainer ? 'market.edit.save' : 'market.edit.propose', { n: base })}>
          <p className="settings-hint">{t('market.edit.base', { n: base })}</p>
          {item.kind === 'APP'
            ? <Upload directory title={t('market.putUp.app.folder')} subtitle={t('market.edit.appFolderHint', { name: item.name })} onFiles={readFolder} />
            : (
              <>
                <FormGroup label={t('market.skill.condition')} htmlFor="mk-edit-desc">
                  <textarea id="mk-edit-desc" rows={2} value={description} onChange={(e) => setDescription(e.target.value)} />
                </FormGroup>
                <FormGroup label={t('market.skill.body')} htmlFor="mk-edit-body">
                  <textarea id="mk-edit-body" rows={8} value={body} onChange={(e) => setBody(e.target.value)} />
                </FormGroup>
              </>
            )}
          <FormGroup label={t('market.note')} htmlFor="mk-edit-note">
            <input id="mk-edit-note" value={note} onChange={(e) => setNote(e.target.value)} />
          </FormGroup>
          {error && <Alert tone="error" compact>{error}</Alert>}
          <div className="mk-actions">
            <Button size="sm" onClick={() => setEditing(false)}>{t('part.cancel')}</Button>
            <Button size="sm" variant="primary" data-testid="market-edit-submit" disabled={item.kind === 'APP' && !app} onClick={submit}>
              {t(maintainer ? 'market.edit.saveDo' : 'market.edit.proposeDo')}
            </Button>
          </div>
        </Card>
      )}
    </div>
  );
}

function RevisionsSection({ item, maintainer, act }: { item: api.Item; maintainer: boolean; act: Act }) {
  const prefs = useTimePrefs();
  const [rows, setRows] = useState<api.Revision[] | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  useEffect(() => {
    api.revisions(item.id).then(setRows, (e: unknown) => setFailed(refusalText(e)));
  }, [item.id, item.latest.number]);

  const revert = async (n: number) => {
    if (!(await confirmDialog(t('market.revert.confirm', { n, next: item.latest.number + 1 }), { confirmLabel: t('market.revert') }))) return;
    act(() => api.revert(item.id, item.latest.number, n), t('market.saved', { n: item.latest.number + 1 }));
  };

  if (failed) return <LoadFailed detail={failed} />;
  if (!rows) return <Loading />;
  return (
    <AdminTable compact>
      <thead>
        <tr><th>{t('market.revision')}</th><th>{t('market.savedBy')}</th><th>{t('market.savedAt')}</th><th>{t('market.note')}</th><th className="admin-table__actions" /></tr>
      </thead>
      <tbody>
        {rows.map((r) => (
          <tr key={r.number}>
            <td>r{r.number}{r.proposal !== undefined && <> <Pill>{t('market.fromProposal', { n: r.proposal })}</Pill></>}</td>
            <td><Person userId={r.savedBy} /></td>
            <td>{r.savedAt ? formatTimestamp(r.savedAt, prefs) : '—'}</td>
            <td><Clip text={r.note ?? ''} /></td>
            <td className="admin-table__actions">
              {maintainer && r.number !== item.latest.number && (
                <Button size="xs" onClick={() => void revert(r.number)}>{t('market.revert')}</Button>
              )}
            </td>
          </tr>
        ))}
      </tbody>
    </AdminTable>
  );
}

const PROPOSAL_TONE: Record<api.ProposalState, StatusTone> = { OPEN: 'neutral', TAKEN: 'success', DECLINED: 'error', WITHDRAWN: 'neutral' };

function ProposalsSection({ item, me, maintainer, act }: { item: api.Item; me?: string; maintainer: boolean; act: Act }) {
  const prefs = useTimePrefs();
  const [rows, setRows] = useState<api.Proposal[] | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  const [version, setVersion] = useState(0);
  useEffect(() => {
    api.proposals(item.id).then(setRows, (e: unknown) => setFailed(refusalText(e)));
  }, [item.id, item.latest.number, version]);
  const after = () => setVersion((v) => v + 1);

  if (failed) return <LoadFailed detail={failed} />;
  if (!rows) return <Loading />;
  if (rows.length === 0) return <AdminTableEmpty>{t('market.proposals.empty')}</AdminTableEmpty>;
  return (
    <div className="mk-section">
      {rows.map((p) => (
        <Card key={p.number} title={`#${p.number} · ${p.author.name ?? p.author.id}`}
          subtitle={`${t('market.proposal.on', { n: p.base })}${p.createdAt ? ` · ${formatTimestamp(p.createdAt, prefs)}` : ''}`}
          actions={<StatusBadge tone={PROPOSAL_TONE[p.state]}>{t(`market.proposal.state.${p.state}` as StringKey)}</StatusBadge>}>
          {p.note && <p>{p.note}</p>}
          {item.kind === 'SKILL'
            ? (
              <>
                <KvList items={[{ label: t('market.skill.condition'), value: p.description ?? '—' }]} />
                <CodePreview block>{p.body ?? ''}</CodePreview>
              </>
            )
            : <KvList items={[{ label: t('market.title.app'), value: p.title ?? '—' }, { label: t('market.bundle'), value: <CodePreview>{p.bundleHash ?? '—'}</CodePreview> }]} />}
          {p.state === 'OPEN' && (
            <div className="mk-actions">
              {maintainer && (
                <>
                  <Button size="sm" variant="primary" data-testid={`market-take-${p.number}`}
                    onClick={() => act(async () => { const next = await api.take(item.id, p.number); after(); return next; }, t('market.saved', { n: item.latest.number + 1 }))}>
                    {t('market.proposal.take')}
                  </Button>
                  <Button size="sm" onClick={() => act(async () => { await api.decline(item.id, p.number); after(); })}>{t('market.proposal.decline')}</Button>
                </>
              )}
              {me !== undefined && p.author.id === me && (
                <Button size="sm" onClick={() => act(async () => { await api.withdraw(item.id, p.number); after(); })}>{t('market.proposal.withdraw')}</Button>
              )}
            </div>
          )}
        </Card>
      ))}
    </div>
  );
}

function UsesSection({ item }: { item: api.Item }) {
  const prefs = useTimePrefs();
  return (
    <div className="mk-section">
      <p className="settings-hint">{t(item.kind === 'APP' ? 'market.uses.app' : 'market.uses.skill')}</p>
      {item.uses.length === 0
        ? <AdminTableEmpty>{t('market.uses.empty')}</AdminTableEmpty>
        : (
          <AdminTable compact>
            <thead><tr><th>{t('market.uses.person')}</th><th className="admin-table__num">{t('market.uses.count')}</th><th>{t('market.uses.last')}</th></tr></thead>
            <tbody>
              {item.uses.map((u) => (
                <tr key={u.person.id}>
                  <td><Person userId={u.person.id} name={u.person.name} /></td>
                  <td className="admin-table__num">{u.count}</td>
                  <td>{u.lastUsedAt ? formatTimestamp(u.lastUsedAt, prefs) : '—'}</td>
                </tr>
              ))}
            </tbody>
          </AdminTable>
        )}
    </div>
  );
}

function KeepSection({ item, maintainer, admin, act, onTakenDown }: { item: api.Item; maintainer: boolean; admin: boolean; act: Act; onTakenDown: () => void }) {
  const [requirements, setRequirements] = useState(item.requirements ?? '');
  const [to, setTo] = useState('');
  const [setTo_, setSetTo] = useState('');
  const orphaned = admin && item.maintainer.left;
  useHoldsUnsent((maintainer && (requirements.trim() !== (item.requirements ?? '').trim() || (!item.offeredTo && to.trim() !== '')))
    || (orphaned === true && setTo_.trim() !== ''), true);

  const takeDown = async () => {
    if (!(await confirmDialog(t('market.takeDown.confirm', { name: item.name, n: item.picks }), { danger: true, confirmLabel: t('market.takeDown') }))) return;
    api.takeDown(item.id).then(() => { showAlert(t('market.takenDown'), 'success'); onTakenDown(); }, (e: unknown) => showAlert(refusalText(e), 'error'));
  };

  return (
    <div className="mk-section">
      {maintainer && (
        <Card title={t('market.requirements')}>
          <Requirements id="mk-keep-req" value={requirements} onChange={setRequirements} />
          <div className="mk-actions">
            <Button size="sm" disabled={[...requirements].length > REQUIREMENTS_MAX} onClick={() => act(() => api.editRequirements(item.id, requirements), t('market.done'))}>{t('part.save')}</Button>
          </div>
        </Card>
      )}
      {maintainer && (
        <Card title={t('market.handover')}>
          <p className="settings-hint">{t('market.handover.hint')}</p>
          {item.offeredTo
            ? (
              <div className="mk-inline">
                <span>{t('market.handover.standing', { name: item.offeredTo.name ?? item.offeredTo.id })}</span>
                <Button size="sm" onClick={() => act(() => api.handOver(item.id))}>{t('market.handover.withdraw')}</Button>
              </div>
            )
            : (
              <div className="mk-inline">
                <input className="settings-input" aria-label={t('market.handover.to')} placeholder={t('market.handover.to')} value={to} onChange={(e) => setTo(e.target.value)} />
                <Button size="sm" disabled={to.trim() === ''} data-testid="market-hand-over" onClick={() => act(() => api.handOver(item.id, to.trim()), t('market.handover.offered'))}>{t('market.handover.offer')}</Button>
              </div>
            )}
        </Card>
      )}
      {orphaned && (
        <Card title={t('market.setMaintainer')}>
          <p className="settings-hint">{t('market.setMaintainer.hint')}</p>
          <div className="mk-inline">
            <input className="settings-input" aria-label={t('market.handover.to')} placeholder={t('market.handover.to')} value={setTo_} onChange={(e) => setSetTo(e.target.value)} />
            <Button size="sm" disabled={setTo_.trim() === ''} onClick={() => act(() => api.setMaintainer(item.id, setTo_.trim()), t('market.done'))}>{t('market.setMaintainer.do')}</Button>
          </div>
        </Card>
      )}
      <Card title={t('market.takeDown')}>
        <Alert tone="warning" compact>{t('market.takeDown.warning')}</Alert>
        <div className="mk-actions">
          <Button size="sm" variant="danger" data-testid="market-take-down" onClick={() => void takeDown()}>{t('market.takeDown')}</Button>
        </div>
      </Card>
    </div>
  );
}
