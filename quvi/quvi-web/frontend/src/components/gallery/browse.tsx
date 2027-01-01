import { useState, type CSSProperties, type ReactNode } from 'react';
import { AdminTable } from '../AdminTable';
import { EmptyState } from '../EmptyState';
import {
  Explorer, ExplorerBack, ExplorerBranch, ExplorerDetail, ExplorerGroup, ExplorerItem, ExplorerNav, ExplorerSearch, ExplorerTop,
} from '../Explorer';
import { FramedList, FramedNav, type FramedNavGroup, type FramedNavItem } from '../FramedList';
import { ItemTabs } from '../ItemTabs';
import { ListFolderHead, ListFolderNewButton, ListFolderPlaceholder, ListFolderRows, listFolderTableClass } from '../ListFolder';
import { NO_FOLDER, groupItems, place, type FolderState } from '../listFolderCore';
import { Menu } from '../Menu';
import { StatusBadge } from '../StatusBadge';
import { Section } from './Section';

const noop = () => {};

// `grow` for frames side by side in a gallery row.
function Frame({ height = 320, grow, children }: { height?: number; grow?: boolean; children: ReactNode }) {
  const style: CSSProperties = grow ? { height, flex: '1 1 16rem' } : { height };
  return <div className="gallery-frame" style={style}>{children}</div>;
}

// ── explorer ────────────────────────────────────────────────────────────────

const COLUMNS = ['order_id', 'customer_id', 'order_date', 'amount'];

function ExplorerSpecimen() {
  const [query, setQuery] = useState('');
  const [expanded, setExpanded] = useState(true);
  const [opened, setOpened] = useState('orders.amount');
  const hit = (s: string) => s.toLowerCase().includes(query.trim().toLowerCase());
  const go = (id: string) => (ev: { preventDefault: () => void }) => { ev.preventDefault(); setOpened(id); };
  return (
    <Frame>
      <Explorer>
        <ExplorerNav aria-label="Semantic Layer" head={<ExplorerSearch placeholder="Search by name or description" aria-label="Search"
          value={query} onChange={(ev) => setQuery(ev.target.value)} />}>
          <ExplorerTop href="#" active={opened === 'all'} onClick={go('all')}>Overview</ExplorerTop>
          <ExplorerGroup label="Semantic Tables" count={3} />
          <ExplorerBranch name="orders" expanded={expanded} onToggle={() => setExpanded(!expanded)}>
            <ExplorerItem href="#" name="orders" active={opened === 'orders'} onClick={go('orders')} />
          </ExplorerBranch>
          {expanded && COLUMNS.filter(hit).map((c) => (
            <ExplorerItem key={c} href="#" name={c} child active={opened === `orders.${c}`} onClick={go(`orders.${c}`)} />
          ))}
          <ExplorerItem href="#" name="monthly_revenue_by_region_and_channel_2025" tail={10} meta="Unverified" onClick={go('rev25')}
            active={opened === 'rev25'} title="Split ellipsis keeps the last 10 characters" />
          <ExplorerItem href="#" name="monthly_revenue_by_region_and_channel_2026" tail={10} flag="error" flagLabel="Has errors" onClick={go('rev26')}
            active={opened === 'rev26'} />
          <ExplorerItem href="#" name="legacy_shipments" muted meta="1,204" metaCount flag="warn" flagLabel="Has warnings" onClick={go('legacy')}
            active={opened === 'legacy'} />
          <ExplorerGroup label="Expressions" count="1/4" onAdd={noop} addLabel="Add Expression" />
          <ExplorerItem href="#" name="net_amount" meta="EXPRESSION() · orders · returns" onClick={go('net')} active={opened === 'net'} />
          <ExplorerGroup label="Joins" count={2} href="#" active />
        </ExplorerNav>
        <ExplorerDetail>
          <h3>{opened}</h3>
          <p>The navigator and this panel scroll on their own.</p>
        </ExplorerDetail>
      </Explorer>
    </Frame>
  );
}

// ── framed-list ─────────────────────────────────────────────────────────────

const NODES: FramedNavGroup[] = [
  {
    label: 'Sales agent',
    actions: <Menu size="xs" items={[{ label: 'Rename', onSelect: noop }, { label: 'Delete', onSelect: noop, danger: true }]} />,
    items: [
      { id: 'n1', label: 'Answer questions', mark: { tone: 'success', label: 'On' }, tags: [{ label: 'Webhook' }] },
      { id: 'n2', label: 'Summarize the week', mark: { tone: 'warning', label: 'Waiting for review' }, tags: [{ label: 'Waiting', tone: 'warning' }] },
      { id: 'n3', label: 'Nightly refresh', mark: { tone: 'running', label: 'Running' }, sub: '3 min ago' },
      { id: 'n4', label: 'Old export', off: true, mark: { tone: 'error', label: 'Rejected' } },
    ],
  },
  {
    label: 'Built-in prompts',
    items: [
      { id: 'p1', label: 'answer_style.ko', head: 'answer_style', lock: 'Cannot be edited' },
      { id: 'p2', label: 'answer_style.en', head: 'answer_style', lock: 'Cannot be edited' },
      { id: 'p3', label: 'sql_rules', sub: 'v4' },
    ],
  },
  { id: 'empty', label: 'Archive', items: [], keep: true, emptyText: 'Drop rows here to put them in this folder' },
];

const NAMES: Record<string, string> = Object.fromEntries(NODES.flatMap((g) => g.items).map((it) => [it.id, it.label]));

function FramedListSpecimen() {
  const [open, setOpen] = useState(true);
  const [query, setQuery] = useState('');
  const [ids, setIds] = useState(['n1', 'n2', 'p1', 'n4']);
  const [active, setActive] = useState<string | null>('n1');
  const openTab = (id: string) => { setIds((prev) => (prev.includes(id) ? prev : [...prev, id])); setActive(id); };
  const closeTab = (id: string) => {
    const at = ids.indexOf(id);
    const next = ids.filter((x) => x !== id);
    setIds(next);
    if (id === active) setActive(next[Math.min(at, next.length - 1)] ?? null);
  };
  return (
    <Frame height={360}>
      <FramedList title="Nodes" open={open} onOpenChange={setOpen} searchLabel="Search Nodes" query={query} onQuery={setQuery}
        panelId="galleryFramedPanel"
        nav={<FramedNav aria-label="Nodes" groups={NODES} active={active} onPick={openTab} query={query} noMatchText="No Node matches."
          legend={<>● verdict · tag = kind</>} />}
        tabs={<ItemTabs aria-label="Open Nodes" panelId="galleryFramedPanel" active={active} onOpen={setActive} onClose={closeTab}
          tabs={ids.map((id) => ({ id, name: NAMES[id], dirty: id === 'n2', off: id === 'n4' }))} />}>
        {active ? <><h3>{NAMES[active]}</h3><p>The panel draws the open tab.</p></> : <EmptyState>Pick a Node on the left.</EmptyState>}
      </FramedList>
    </Frame>
  );
}

function FramedListClosed() {
  return (
    <Frame height={160}>
      <FramedList title="Nodes" open={false} onOpenChange={noop} searchLabel="Search Nodes" query="" onQuery={noop}
        nav={<FramedNav aria-label="Nodes" groups={NODES} active="n1" onPick={noop} noMatchText="No Node matches." />}
        tabs={<ItemTabs aria-label="Open Nodes" active="n1" onOpen={noop} onClose={noop}
          tabs={[{ id: 'n1', name: 'Answer questions' }, { id: 'n3', name: 'Nightly refresh' }]} />}>
        <p>Folded: the tab strip steps aside by the button's room.</p>
      </FramedList>
    </Frame>
  );
}

interface Server { id: string; name: string }
const SERVERS: Server[] = [
  { id: 's1', name: 'Warehouse tools' }, { id: 's2', name: 'Ticket desk' }, { id: 's3', name: 'File search' }, { id: 's4', name: 'Calendar' },
];

function FramedNavFolders() {
  const [state, setState] = useState<FolderState>({ folders: [{ id: 'f1', name: 'Internal' }, { id: 'f2', name: 'Vendor' }], assign: { s1: 'f1', s2: 'f1' } });
  const [shut, setShut] = useState(new Set<string>(['f2']));
  const toItem = (s: Server): FramedNavItem => ({ id: s.id, label: s.name });
  const groups: FramedNavGroup[] = groupItems(state, SERVERS, (s) => s.id, false, 'No folder').map((g) => ({
    id: g.id, label: g.name, items: g.rows.map(toItem), keep: true,
    emptyText: g.id === NO_FOLDER ? 'Drop here to take it out of its folder' : 'Drop rows here to put them in this folder',
    actions: g.id === NO_FOLDER ? undefined : <Menu size="xs" items={[{ label: 'Rename', onSelect: noop }, { label: 'Delete', onSelect: noop, danger: true }]} />,
  }));
  return (
    <div className="gallery-row" style={{ alignItems: 'stretch' }}>
      <Frame height={300} grow>
        <FramedNav aria-label="Servers" groups={groups} active="s1" onPick={noop} noMatchText="No server matches."
          isOpen={(g) => !shut.has(g.id ?? '')}
          onToggleGroup={(g) => setShut((prev) => { const n = new Set(prev); if (n.has(g.id ?? '')) n.delete(g.id ?? ''); else n.add(g.id ?? ''); return n; })}
          move={{ folders: state.folders, onMove: (id, to) => setState((s) => place(s, id, to)) }} />
      </Frame>
      <Frame height={300} grow>
        <FramedNav aria-label="Drop target" active={null} onPick={noop} noMatchText="No server matches."
          groups={[{ ...groups[0], drop: true }, ...groups.slice(1).map((g) => (g.id === 'f2' ? { ...g, items: [] } : g))]} />
      </Frame>
      <Frame height={300} grow>
        <FramedNav aria-label="No match" groups={groups} active={null} onPick={noop} query="zzz" noMatchText="No server matches." />
      </Frame>
    </div>
  );
}

// ── list-folder ─────────────────────────────────────────────────────────────

interface Trigger { id: string; name: string; status: 'success' | 'error' | 'neutral'; runs: number }
const TRIGGERS: Trigger[] = [
  { id: 't1', name: 'Daily sales digest', status: 'success', runs: 42 },
  { id: 't2', name: 'Stock below threshold', status: 'error', runs: 7 },
  { id: 't3', name: 'Weekly churn report', status: 'success', runs: 12 },
  { id: 't4', name: 'New ticket summary', status: 'neutral', runs: 0 },
];
const STATUS_WORD = { success: 'Passed', error: 'Failed', neutral: 'Not run' } as const;

function ListFolderSpecimen() {
  const [state, setState] = useState<FolderState>({
    folders: [{ id: 'f1', name: 'Reports' }, { id: 'f2', name: 'Alerts' }, { id: 'f3', name: 'Empty folder' }],
    assign: { t1: 'f1', t3: 'f1', t2: 'f2' },
  });
  return (
    <>
      <div className="gallery-row"><ListFolderNewButton /></div>
      <AdminTable inertRows className={listFolderTableClass(state)}>
        <thead><tr><th>Name</th><th>Status</th><th className="admin-table__num">Runs</th></tr></thead>
        <tbody>
          <ListFolderRows items={TRIGGERS} idOf={(x) => x.id} nameOf={(x) => x.name} folders={state} colSpan={3} collapseKey="gallery.listFolder.collapsed"
            onMove={(id, to) => setState((s) => place(s, id, to))} onRename={noop} onDelete={noop}
            renderRow={(x, kit) => (
              <tr key={x.id} {...kit.rowProps}>
                <td>{kit.grip}{x.name}</td>
                <td><StatusBadge tone={x.status}>{STATUS_WORD[x.status]}</StatusBadge></td>
                <td className="admin-table__num">{x.runs}</td>
              </tr>
            )} />
        </tbody>
      </AdminTable>
    </>
  );
}

function ListFolderStates() {
  return (
    <AdminTable inertRows className="list-folder-table">
      <thead><tr><th>States</th><th>Status</th></tr></thead>
      <tbody>
        <ListFolderHead folderId="a" name="Open folder" count={2} open onToggle={noop} colSpan={2} onRename={noop} onDelete={noop} />
        <tr className="list-folder__row list-folder__row--dragging"><td>Row being dragged</td><td /></tr>
        <tr className="list-folder__row list-folder__row--moved"><td>Row just moved</td><td /></tr>
        <ListFolderHead folderId="b" name="Collapsed folder" count={5} open={false} onToggle={noop} colSpan={2} onRename={noop} onDelete={noop} />
        <ListFolderHead folderId="c" name="Drop target" count={1} open onToggle={noop} colSpan={2} drop bump />
        <tr className="list-folder__row list-folder__row--drop"><td>Row inside the drop target</td><td /></tr>
        <ListFolderHead folderId="d" name="Empty folder" count={0} open onToggle={noop} colSpan={2} />
        <ListFolderPlaceholder colSpan={2} />
        <ListFolderHead folderId="e" name="Empty folder, drop target" count={0} open onToggle={noop} colSpan={2} drop />
        <ListFolderPlaceholder colSpan={2} drop />
        <ListFolderHead folderId={NO_FOLDER} name="No folder" count={0} open onToggle={noop} colSpan={2} />
        <ListFolderPlaceholder outside colSpan={2} />
      </tbody>
    </AdminTable>
  );
}

function ListFolderReadOnly() {
  const state: FolderState = { folders: [{ id: 'f1', name: 'Reports' }], assign: { t1: 'f1' } };
  return (
    <AdminTable inertRows className={listFolderTableClass(state, true)}>
      <thead><tr><th>Read-only — folds, no grips</th><th className="admin-table__num">Runs</th></tr></thead>
      <tbody>
        <ListFolderRows items={TRIGGERS.slice(0, 2)} idOf={(x) => x.id} nameOf={(x) => x.name} folders={state} colSpan={2} readOnly
          collapseKey="gallery.listFolder.readOnly" onMove={noop}
          renderRow={(x, kit) => <tr key={x.id} {...kit.rowProps}><td>{x.name}</td><td className="admin-table__num">{x.runs}</td></tr>} />
      </tbody>
    </AdminTable>
  );
}

export function BrowseParts() {
  return (
    <>
      <Section name="explorer">
        <ExplorerSpecimen />
        <Frame height={140}>
          <Explorer single>
            <ExplorerDetail><p><code>single</code> — no navigator, the detail takes the whole width.</p></ExplorerDetail>
          </Explorer>
        </Frame>
        <Frame height={180}>
          <Explorer steps detail>
            <ExplorerBack href="#">Semantic Tables</ExplorerBack>
            <ExplorerNav aria-label="Steps"><ExplorerItem href="#" name="orders" active /></ExplorerNav>
            <ExplorerDetail><p><code>steps detail</code> — at 900px or narrower only the detail shows, under a sticky way back.</p></ExplorerDetail>
          </Explorer>
        </Frame>
      </Section>
      <Section name="framed-list">
        <FramedListSpecimen />
        <FramedListClosed />
        <FramedNavFolders />
      </Section>
      <Section name="list-folder">
        <ListFolderSpecimen />
        <ListFolderStates />
        <ListFolderReadOnly />
      </Section>
    </>
  );
}
