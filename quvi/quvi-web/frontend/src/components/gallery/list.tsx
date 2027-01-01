import { useState, type CSSProperties } from 'react';
import { AdminBulkbar } from '../AdminBulkbar';
import {
  AdminFilterActions, AdminFilterEnd, AdminFilterGroup, AdminFilterInput, AdminFilterRow, AdminFilters, AdminFilterSearch,
  AdminFilterSelect,
} from '../AdminFilters';
import { AdminList } from '../AdminList';
import { AdminPageHeader } from '../AdminPageHeader';
import { AdminPagination } from '../AdminPagination';
import { AdminTable, AdminTableEmpty, Clip, RowLinkCell, SortHeader, type Sort } from '../AdminTable';
import { Card } from '../Card';
import { EmptyState } from '../EmptyState';
import { cx } from '../cx';
import { APP_ICONS, AppIcon, SkillIcon } from '../AppIcon';
import { Icon, iconNames } from '../Icon';
import { Logo } from '../Logo';
import { CodePreview } from '../CodePreview';
import { KvList } from '../KvList';
import { Person } from '../Person';
import { ChipButton, Pill, type PillTone } from '../Pill';
import { SectionIndex } from '../SectionIndex';
import { StatusBadge, type StatusTone } from '../StatusBadge';
import { VersionBarSpecimen } from './guide';
import { Section } from './Section';

interface Row { id: number; name: string; kind: 'Table' | 'Metric'; status: StatusTone; owner: string; ownerName?: string; note: string; tokens: number }

const ROWS: Row[] = [
  { id: 1, name: 'Sales by month', kind: 'Table', status: 'success', owner: 'user1', ownerName: 'User One', note: 'Monthly totals per region, refreshed every night after the warehouse load finishes and the late orders are folded in', tokens: 12840 },
  { id: 2, name: 'Orders', kind: 'Table', status: 'error', owner: 'user2', ownerName: 'User Two', note: 'Source query timed out', tokens: 310 },
  { id: 3, name: 'Revenue', kind: 'Metric', status: 'warning', owner: 'user3', note: 'Waiting for review', tokens: 2048 },
  { id: 4, name: 'Active customers', kind: 'Metric', status: 'success', owner: 'user1', ownerName: 'User One', note: 'Distinct customers with an order in the last 30 days', tokens: 980 },
  { id: 5, name: 'Acme shipments', kind: 'Table', status: 'neutral', owner: 'user4', ownerName: 'User Four', note: 'Not run yet', tokens: 0 },
  { id: 6, name: 'Returns', kind: 'Table', status: 'success', owner: 'user2', ownerName: 'User Two', note: 'Return lines joined to the original order line', tokens: 4410 },
  { id: 7, name: 'Gross margin', kind: 'Metric', status: 'error', owner: 'user3', note: 'Division by zero for regions without sales', tokens: 77 },
  { id: 8, name: 'Inventory', kind: 'Table', status: 'success', owner: 'user4', ownerName: 'User Four', note: 'Stock on hand per warehouse at end of day', tokens: 15320 },
];

const STATUS_WORD: Record<StatusTone, string> = { success: 'Passed', error: 'Failed', warning: 'On hold', running: 'Running', neutral: 'Not run' };

function sorted(rows: Row[], sort: Sort): Row[] {
  const sign = sort.dir === 'desc' ? -1 : 1;
  return [...rows].sort((a, b) => {
    const x = a[sort.col as keyof Row] ?? '';
    const y = b[sort.col as keyof Row] ?? '';
    return sign * (typeof x === 'number' && typeof y === 'number' ? x - y : String(x).localeCompare(String(y)));
  });
}

function ListSkeleton() {
  const [sort, setSort] = useState<Sort>({ col: 'name', dir: 'asc' });
  const [picked, setPicked] = useState<Set<number>>(new Set([2, 7]));
  const [page, setPage] = useState(1);
  const toggle = (id: number) => setPicked((prev) => {
    const next = new Set(prev);
    if (next.has(id)) next.delete(id); else next.add(id);
    return next;
  });
  return (
    <div className="gallery-frame">
      {/* The frame is shorter than a screen; a lower floor lets the table, not the root, scroll inside it. */}
      <AdminList style={{ '--admin-list-floor': '6rem' } as CSSProperties}>
        <AdminFilters count={ROWS.length}>
          <AdminFilterSearch />
          <AdminFilterSelect aria-label="Kind" defaultValue="">
            <option value="">All kinds</option>
            <option>Table</option>
            <option>Metric</option>
          </AdminFilterSelect>
          <AdminFilterSelect aria-label="Status" set defaultValue="failed">
            <option value="">All statuses</option>
            <option value="failed">Failed</option>
          </AdminFilterSelect>
          <AdminFilterActions>
            <button type="button" className="button button--primary button--sm">Search</button>
            <button type="button" className="button button--dark button--sm">Reset</button>
          </AdminFilterActions>
        </AdminFilters>
        <AdminTable inertRows>
          <thead>
            <tr>
              <th className="admin-table__pick"><input type="checkbox" aria-label="Pick all" /></th>
              <SortHeader column="name" sort={sort} onSort={setSort}>Name</SortHeader>
              <th>Kind</th>
              <SortHeader column="status" sort={sort} onSort={setSort}>Status</SortHeader>
              <th>Owner</th>
              <th>Note</th>
              <SortHeader column="tokens" sort={sort} onSort={setSort} firstDir="desc" className="admin-table__num">Tokens</SortHeader>
              <th className="admin-table__actions" />
            </tr>
          </thead>
          <tbody>
            {sorted(ROWS, sort).map((row) => (
              <tr key={row.id} className={picked.has(row.id) ? 'highlighted' : undefined}>
                <td className="admin-table__pick">
                  <input type="checkbox" aria-label={`Pick ${row.name}`} checked={picked.has(row.id)} onChange={() => toggle(row.id)} />
                </td>
                <td>{row.name}</td>
                <td className="cell-wrap"><Pill tone={row.kind === 'Table' ? 'blue' : 'purple'} uppercase>{row.kind}</Pill></td>
                <td><StatusBadge tone={row.status}>{STATUS_WORD[row.status]}</StatusBadge></td>
                <td><Person userId={row.owner} name={row.ownerName} /></td>
                <td className="cell-wrap cell-wrap--min"><Clip text={row.note} /></td>
                <td className="admin-table__num">{row.tokens.toLocaleString('en')}</td>
                <td className="admin-table__actions">
                  <button type="button" className="button button--dark button--xs">Edit</button>
                </td>
              </tr>
            ))}
          </tbody>
        </AdminTable>
        <AdminPagination page={page} pageCount={12} onPage={setPage} />
        <AdminBulkbar count={picked.size} bottom actions={(
          <>
            <button type="button" className="button button--dark button--sm">Run</button>
            <button type="button" className="button button--danger button--sm">Delete</button>
          </>
        )} />
      </AdminList>
    </div>
  );
}

function TableVariants() {
  return (
    <>
      <div className="gallery-row">
        <span className="admin-table-count">Rows <strong>3</strong></span>
      </div>
      <AdminTable edges>
        <thead>
          <tr><th>Link row</th><th>cell-fill (SQL preview)</th><th>cell-clip</th><th>cell-clip--narrow</th><th>clamp</th><th className="admin-table__num">Count</th></tr>
        </thead>
        <tbody>
          <tr>
            <RowLinkCell href="#sales">Sales by month</RowLinkCell>
            <td className="cell-fill" title="SELECT region, SUM(amount) FROM sales GROUP BY region ORDER BY 2 DESC">
              SELECT region, SUM(amount) FROM sales GROUP BY region ORDER BY 2 DESC
            </td>
            <td className="cell-clip" title="/data/exports/acme/2026/12/sales_by_month.csv">/data/exports/acme/2026/12/sales_by_month.csv</td>
            <td className="cell-clip cell-clip--narrow"><Pill tone="indigo">Long kind name here</Pill></td>
            <td className="cell-wrap">
              <StatusBadge tone="error">Failed</StatusBadge>
              <span className="admin-table__clamp admin-table__reason admin-table__reason--error" title="Source query timed out after 30 seconds while scanning the full table">
                Source query timed out after 30 seconds while scanning the full table
              </span>
            </td>
            <td className="admin-table__num">1,204</td>
          </tr>
          <tr className="admin-table__row--current">
            <RowLinkCell href="#orders">Orders (current)</RowLinkCell>
            <td className="cell-fill">SELECT * FROM orders</td>
            <td className="cell-clip"><span className="admin-table__muted">Default</span></td>
            <td className="cell-clip cell-clip--narrow"><Pill tone="green">Short</Pill></td>
            <td className="cell-wrap"><StatusBadge tone="success">Passed</StatusBadge></td>
            <td className="admin-table__num">87</td>
          </tr>
          <tr className="admin-table__row--own">
            <RowLinkCell href="#returns">Returns (own row)</RowLinkCell>
            <td className="cell-fill">SELECT * FROM returns</td>
            <td className="cell-clip"><Clip as="code" text="returns.line_id" /></td>
            <td className="cell-clip cell-clip--narrow"><Pill tone="amber">Draft</Pill></td>
            <td className="cell-wrap"><StatusBadge tone="warning">On hold</StatusBadge></td>
            <td className="admin-table__num">3</td>
          </tr>
        </tbody>
      </AdminTable>
      <AdminTable compact inertRows>
        <thead><tr><th>Group head · fold rows · compact</th><th className="admin-table__num">Value</th></tr></thead>
        <tbody>
          <tr><th className="admin-table__group" colSpan={2}>Pipeline A</th></tr>
          <tr className="fold-toggle fold-toggle--open"><td>Notice text</td><td className="admin-table__num">2</td></tr>
          <tr className="fold-body"><td colSpan={2}>{'First line of the notice.\nSecond line, kept as typed.'}</td></tr>
          <tr className="fold-toggle fold-toggle--empty"><td>Nothing to unfold</td><td className="admin-table__num">0</td></tr>
        </tbody>
      </AdminTable>
      <AdminTable empty={<AdminTableEmpty />}>
        <thead><tr><th>Name</th><th>Owner</th></tr></thead>
        <tbody />
      </AdminTable>
      <div className="gallery-row">
        <span className="clip-tail" title="https://example.com/very/long/path/to/the/report.csv">
          <span className="clip-tail__head">https://example.com/very/long/path/to/the/</span>
          <span className="clip-tail__tail">report.csv</span>
        </span>
      </div>
    </>
  );
}

function FilterVariants() {
  return (
    <>
      <AdminFilters count={null}>
        <AdminFilterInput placeholder="Name" />
        <AdminFilterInput placeholder="Owner" set defaultValue="user1" />
        <AdminFilterGroup label="From" htmlFor="gallery-from">
          <AdminFilterInput id="gallery-from" type="date" defaultValue="2026-12-01" />
        </AdminFilterGroup>
        <AdminFilterActions>
          <button type="button" className="button button--primary button--sm">Search</button>
          <button type="button" className="button button--dark button--sm">Reset</button>
        </AdminFilterActions>
      </AdminFilters>
      <AdminFilters stacked>
        <AdminFilterRow>
          <AdminFilterSearch placeholder="Question or SQL" />
          <AdminFilterGroup label="Period">
            <AdminFilterInput aria-label="From" type="date" defaultValue="2026-12-01" />
            <AdminFilterInput aria-label="To" type="date" defaultValue="2026-12-15" />
          </AdminFilterGroup>
          <AdminFilterEnd>
            <button type="button" className="button button--primary button--sm">Search</button>
          </AdminFilterEnd>
        </AdminFilterRow>
        <AdminFilterRow sub>
          <AdminFilterSelect aria-label="Account" defaultValue=""><option value="">All accounts</option></AdminFilterSelect>
          <AdminFilterSelect aria-label="Kind" set defaultValue="t"><option value="t">Table</option></AdminFilterSelect>
          <AdminFilterSelect aria-label="Status" defaultValue=""><option value="">All statuses</option></AdminFilterSelect>
          <AdminFilterEnd>
            <button type="button" className="button button--dark button--sm">Reset</button>
          </AdminFilterEnd>
        </AdminFilterRow>
      </AdminFilters>
    </>
  );
}

function PaginationVariants() {
  const [a, setA] = useState(1);
  const [b, setB] = useState(8);
  return (
    <>
      <AdminPagination page={a} pageCount={3} onPage={setA} />
      <AdminPagination page={b} pageCount={20} onPage={setB} />
      <AdminPagination steps page={b} pageCount={20} onPage={setB} />
      <AdminPagination steps page={b} pageCount={20} onPage={setB} note="Apps matching “sales”: 392" />
      <AdminPagination steps page={1} pageCount={1} onPage={() => undefined} note="Apps matching “sales”: 4" />
    </>
  );
}

function SectionIndexSample() {
  const [active, setActive] = useState('models');
  return (
    <div style={{ height: '15rem', position: 'relative' }}>
      <SectionIndex fits title="In this tab" legend="Sections with unsaved changes" active={active} onSelect={setActive} aria-label="Sections"
        items={[
          { id: 'models', label: 'Models', meta: '3 models' },
          { id: 'limits', label: 'Limits', meta: '2 changed', dot: 'Unsaved changes' },
          { id: 'tokens', label: 'Token correction' },
          { id: 'version', label: 'Version' },
        ]} />
    </div>
  );
}

const PILL_TONES: PillTone[] = ['blue', 'green', 'red', 'amber', 'purple', 'indigo', 'neutral'];
const STATUS_TONES: StatusTone[] = ['success', 'error', 'warning', 'running', 'neutral'];

export function ListParts() {
  return (
    <>
      <Section name="admin-list">
        <ListSkeleton />
      </Section>

      <Section name="admin-filters">
        <FilterVariants />
      </Section>

      <Section name="admin-table">
        <TableVariants />
      </Section>

      <Section name="admin-pagination">
        <PaginationVariants />
      </Section>

      <Section name="admin-bulkbar">
        <AdminBulkbar count={3} actions={(
          <>
            <button type="button" className="button button--dark button--sm">Move to folder</button>
            <button type="button" className="button button--danger button--sm">Delete</button>
          </>
        )} />
      </Section>

      <Section name="admin-page-header">
        <div>
          <AdminPageHeader backHref="#list?tab=all&page=2" left={(
            <>
              <Pill tone="blue" uppercase>Table</Pill>
              <strong>Sales by month</strong>
              <StatusBadge tone="success">Passed</StatusBadge>
            </>
          )} right={(
            <>
              <button type="button" className="button button--dark button--sm">Run</button>
              <button type="button" className="button button--danger button--sm">Delete</button>
            </>
          )} />
          <KvList items={[
            { label: 'Owner', value: <Person userId="user1" name="User One" /> },
            { label: 'Rows', value: '1,204' },
          ]} />
        </div>
      </Section>

      <Section name="empty-state">
        <EmptyState>
          <p>Nothing here yet.</p>
          <button type="button" className="button button--primary button--sm">Create</button>
        </EmptyState>
      </Section>

      <Section name="card">
        <Card title="Sales by month">Body text of a plain card.</Card>
        <Card title="Connection" subtitle="warehouse-primary.example.com:5432/analytics" footer="Updated 2 hours ago"
          actions={<button type="button" className="button button--dark button--xs">Edit</button>}>
          A card with a bar header, a subtitle that shortens, actions and a footer.
        </Card>
        <Card title="Try it" bar>A bar header with nothing beside the title, to line up with sibling cards that have handles.</Card>
        <Card>A card with no header.</Card>
        <Card soft>A soft card, one thing of its own.</Card>
      </Section>

      <Section name="kv-list">
        <KvList title="Receives" titleActions={<button type="button" className="button button--dark button--xs">Add</button>} items={[
          { label: 'Universe', value: 'Acme' },
          { label: 'Region', value: 'All', sub: true },
          { label: 'Address', value: 'https://example.com/a/very/long/path/without/any/spaces/that/must/wrap/anywhere/to/fit' },
          { label: 'Tables', value: <><Pill tone="blue">orders</Pill><Pill tone="blue">returns</Pill><Pill tone="blue">sales</Pill></>, chips: true },
          { label: 'Note', value: <span className="kv-list__note">Read only</span> },
        ]} />
        <div style={{ width: 260 }}>
          <KvList stacked items={[
            { label: 'Redirect', value: 'https://example.com/a/very/long/path/without/any/spaces' },
            { label: 'Client', value: 'cli-tool' },
          ]} />
        </div>
      </Section>

      <Section name="code-preview">
        <p>Key <CodePreview>JBSWY3DPEHPK3PXP</CodePreview> goes into the app.</p>
        <CodePreview block>{'SELECT region, sum(amount)\n  FROM sales\n GROUP BY region'}</CodePreview>
        <CodePreview block diff="old">limit: 100</CodePreview>
        <CodePreview block diff="new">limit: 500</CodePreview>
        <div style={{ width: 220 }}><CodePreview clip>sales.orders.region, sales.orders.amount, sales.orders.created_at</CodePreview></div>
        <p>One-time secret <CodePreview value>qv_7f3k2m9x</CodePreview></p>
      </Section>

      <Section name="pill">
        <div className="gallery-row">
          {PILL_TONES.map((tone) => <Pill key={tone} tone={tone}>{tone}</Pill>)}
        </div>
        <div className="gallery-row">
          {PILL_TONES.map((tone) => <Pill key={tone} tone={tone} rounded uppercase>{tone}</Pill>)}
        </div>
        <div className="gallery-row">
          <span className="pill pill--blue pill--split"><span className="pill__key">user</span><span className="pill__value">user1</span></span>
          <span className="pill-row"><Pill tone="green">current</Pill><span className="pill-note">stale for 2 days</span></span>
        </div>
        <div className="gallery-row">
          <ChipButton pressed={false}><Pill tone="blue" rounded>Edit 12</Pill></ChipButton>
          <ChipButton pressed><Pill tone="red" rounded>Write 3</Pill></ChipButton>
          <ChipButton pressed={false}><StatusBadge tone="error">Blocked 2</StatusBadge></ChipButton>
        </div>
      </Section>

      <Section name="status-badge">
        <div className="gallery-row">
          {STATUS_TONES.map((tone) => <StatusBadge key={tone} tone={tone} filled>{STATUS_WORD[tone]}</StatusBadge>)}
        </div>
        <div className="gallery-row">
          {STATUS_TONES.map((tone) => <StatusBadge key={tone} tone={tone}>{STATUS_WORD[tone]}</StatusBadge>)}
          <StatusBadge tone="error" title="Failed on Sales by month for every region">
            <span className="status-badge__fixed">Failed on</span>
            <span className="status-badge__clip">Sales by month for every region</span>
          </StatusBadge>
        </div>
      </Section>

      <Section name="person">
        <div className="gallery-row">
          <span>Named: <Person userId="user1" name="User One" /></span>
          <span>No name (id only, no part): <Person userId="user9" /></span>
        </div>
      </Section>

      <Section name="section-index">
        <SectionIndexSample />
      </Section>

      <Section name="version-bar">
        <VersionBarSpecimen />
      </Section>

      <Section name="app-icon">
        <div className="gallery-row">
          {(['sm', undefined, 'md', 'lg'] as const).map((size) => (
            <span key={size ?? 'base'} className="gallery-row">
              <AppIcon icon="utensils" name="Meals" size={size} /><AppIcon name="Notes" size={size} /><SkillIcon size={size} />
            </span>
          ))}
        </div>
        <div className="gallery-row">
          {APP_ICONS.map((icon) => <span key={icon} title={icon}><AppIcon icon={icon} name={icon} size="md" /></span>)}
        </div>
      </Section>

      <Section name="avatar">
        <div className="gallery-row">
          {[1, 2, 3, 4, 5, 6].map((tone) => <span key={tone} className="avatar" data-tone={tone}>U{tone}</span>)}
          <span className="avatar" data-kind="agent" data-tone="2">Q</span>
          <span className="avatar avatar--sm" data-tone="3">S</span>
          <span className="avatar avatar--md" data-tone="4">M</span>
          <span className="avatar avatar--lg" data-kind="agent" data-tone="5">AP</span>
          <span className="avatar avatar--sm" data-kind="agent" data-tone="5">Q</span>
          {['megaphone', 'users'].flatMap((name) => ['avatar--sm', '', 'avatar--md'].map((size) => (
            <span key={name + size} className={cx('avatar avatar--room', size)}><Icon name={name} /></span>
          )))}
          <span className="avatar-stack">
            <span className="avatar" data-tone="1">A</span>
            <span className="avatar" data-tone="4">B</span>
            <span className="avatar" data-tone="6">C</span>
          </span>
        </div>
      </Section>

      <Section name="logo">
        <div className="gallery-row"><Logo /><Logo mark /><span className="gallery-on-brand"><Logo onBrand /></span></div>
      </Section>

      <Section name="icon">
        <div className="gallery-row">
          {iconNames().map((name) => (
            <span key={name} className="gallery-row" title={name}><Icon name={name} label={name} /><code>{name}</code></span>
          ))}
        </div>
        <div className="gallery-row">
          <Icon name="search" size="sm" /> <Icon name="search" /> <Icon name="search" size="lg" />
        </div>
      </Section>
    </>
  );
}
