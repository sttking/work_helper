import { useState } from 'react';
import { CardSections, ChangeTable, StoredValues, type Change } from '../ChangeTable';
import { Citation } from '../Citation';
import { CodeCopy, CodeCopyBar } from '../CodeCopy';
import { Icon } from '../Icon';
import { DataGrid, DataGridCell, DataGridEmpty, DataGridHeader, DataGridHeaderCell, DataGridRow } from '../DataGrid';
import { Pill } from '../Pill';
import { ResultPreview } from '../ResultPreview';
import { StatusBadge } from '../StatusBadge';
import { Section } from './Section';

const SQL = 'SELECT region, SUM(amount) AS total\n  FROM sales\n WHERE order_date >= DATE \'2026-01-01\'\n GROUP BY region';
const JSON_TEXT = '{\n  "name": "Sales by month",\n  "limit": 500\n}';

const CASES = [
  { no: 1, question: 'Total sales by region this year', group: 'Sales', ok: true, time: '1.2s' },
  { no: 2, question: 'Monthly order count for the last 12 months, split by channel and compared against the same month a year earlier', group: 'Orders', ok: false, time: '3.8s' },
  { no: 3, question: 'Top 10 products by margin', group: 'Products', ok: true, time: '2.1s' },
  { no: 4, question: 'Active customers last 30 days', group: 'Customers', ok: true, time: '0.9s' },
];
const COLUMNS = '2.75rem 3.5rem minmax(0, 1fr) 8rem 6rem 4.5rem';

const CHANGES: Change[] = [
  { target: 'schedule', from: '0 0 3 * * *', to: '0 17 2 * * WED,FRI', shown: { name: 'Schedule', from: 'Every day at 03:00', to: 'Every Wednesday and Friday at 02:17',
    rawFrom: '0 0 3 * * *', rawTo: '0 17 2 * * WED,FRI' } },
  { target: 'enabled', from: 'false', to: 'true', shown: { name: 'Runs on its schedule', from: 'Off', to: 'On' } },
  { target: 'name', from: 'Sales', to: 'Sales', kept: true, shown: { name: 'Name', from: 'Sales', to: 'Sales' } },
];

function DataGridSpecimen() {
  const [picked, setPicked] = useState<Set<number>>(new Set([2]));
  const [open, setOpen] = useState<number | null>(3);
  const toggle = (no: number) => setPicked((prev) => {
    const next = new Set(prev);
    if (next.has(no)) next.delete(no); else next.add(no);
    return next;
  });
  return (
    <DataGrid columns={COLUMNS}>
      <DataGridHeader>
        <DataGridHeaderCell center><input type="checkbox" aria-label="Pick all on this page" /></DataGridHeaderCell>
        <DataGridHeaderCell>No.</DataGridHeaderCell>
        <DataGridHeaderCell>Question</DataGridHeaderCell>
        <DataGridHeaderCell>Group</DataGridHeaderCell>
        <DataGridHeaderCell>Result</DataGridHeaderCell>
        <DataGridHeaderCell>Time</DataGridHeaderCell>
      </DataGridHeader>
      {CASES.map((c, i) => (
        <DataGridRow key={c.no} even={i % 2 === 0} selected={picked.has(c.no)} onClick={() => setOpen(open === c.no ? null : c.no)}
          detail={open === c.no && <div style={{ padding: '0 0.5rem 0.5rem 6.25rem' }}><CodeCopy lang="sql">{SQL}</CodeCopy></div>}>
          <DataGridCell align="center" onClick={(e) => { e.stopPropagation(); toggle(c.no); }}>
            <input type="checkbox" checked={picked.has(c.no)} readOnly aria-label={`Pick ${c.no}`} />
          </DataGridCell>
          <DataGridCell align="center">{c.no}</DataGridCell>
          <DataGridCell align="middle">
            <span>{c.question}</span>
            {c.no === 2 && <Pill tone="amber">Pass level: Medium</Pill>}
          </DataGridCell>
          <DataGridCell align="middle"><Pill tone="blue">{c.group}</Pill></DataGridCell>
          <DataGridCell align="center"><StatusBadge tone={c.ok ? 'success' : 'error'}>{c.ok ? 'Pass' : 'Fail'}</StatusBadge></DataGridCell>
          <DataGridCell align="center">{c.time}</DataGridCell>
        </DataGridRow>
      ))}
    </DataGrid>
  );
}

const RESULT_COLS = ['region', 'month', 'total', 'orders', 'note'];
const RESULT_ROWS = [
  ['East', '2026-01', '1,204,500', '312', 'Includes late orders folded in after the warehouse load finished'],
  ['West', '2026-01', '980,120', '275', ''],
  ['North', '2026-01', '455,000', '98', ''],
  ['South', '2026-01', '1,010,730', '301', 'Holiday week'],
  ['East', '2026-02', '1,150,000', '298', ''],
  ['West', '2026-02', '1,002,400', '281', ''],
  ['North', '2026-02', '470,900', '102', ''],
  ['South', '2026-02', '995,300', '296', ''],
  ['East', '2026-03', '1,240,050', '320', ''],
];

export function DataParts() {
  return (
    <>
      <Section name="code-copy">
        <CodeCopy lang="sql">{SQL}</CodeCopy>
        <CodeCopy lang="json" fill>{JSON_TEXT}</CodeCopy>
        <div>
          {/* A bar before a box of the screen's own: no `text`, so it copies the box's text. */}
          <CodeCopyBar />
          <pre className="code-preview code-preview--block">2026-12-15 10:42:07 WARN slow query 4.2s user1</pre>
        </div>
        <div>
          {/* The box is hidden, so is its bar. */}
          <CodeCopyBar lang="sql" />
          <pre className="code-preview code-preview--block" hidden>SELECT 1</pre>
          <p>(a bar over a hidden box draws nothing)</p>
        </div>
        <div className="code-copy-bar" style={{ width: 240 }}>
          <span className="code-copy-bar__lang">sql</span>
          <span className="gallery-row">
            <button type="button" className="code-copy-bar__btn" aria-label="Copy">
              <Icon name="copy" />
            </button>
            <button type="button" className="code-copy-bar__btn code-copy-bar__btn--done" aria-label="Copied">
              <Icon name="check" />
            </button>
          </span>
        </div>
      </Section>

      <Section name="change-table">
        <ChangeTable changes={CHANGES} />
        <CardSections sections={[{ name: 'Goes with it', items: ['Index on region', 'Index on month'] }, { name: 'SQL', text: 'SELECT region, SUM(sales)\nFROM sales\nGROUP BY region' }]} />
        <StoredValues tool="SaveThing" changes={CHANGES} />
      </Section>

      <Section name="data-grid">
        <DataGridSpecimen />
        <DataGrid columns={COLUMNS}>
          <DataGridHeader>
            <DataGridHeaderCell center><input type="checkbox" aria-label="Pick all on this page" /></DataGridHeaderCell>
            <DataGridHeaderCell>No.</DataGridHeaderCell>
            <DataGridHeaderCell>Question</DataGridHeaderCell>
            <DataGridHeaderCell>Group</DataGridHeaderCell>
            <DataGridHeaderCell>Result</DataGridHeaderCell>
            <DataGridHeaderCell>Time</DataGridHeaderCell>
          </DataGridHeader>
          <DataGridEmpty>No Eval Cases yet.</DataGridEmpty>
        </DataGrid>
      </Section>

      <Section name="result-preview">
        <ResultPreview label="Result · 9 rows" columns={RESULT_COLS} rows={RESULT_ROWS} />
        <ResultPreview label="Expected · 2 of 5 columns compared" columns={RESULT_COLS} rows={RESULT_ROWS.slice(0, 3)}
          marks={{ compared: { region: 'key', total: 'compared' }, rest: 'not compared' }} />
        <ResultPreview label="Result" columns={[]} rows={[]} />
      </Section>

      <Section name="citation">
        <p>
          Sales are summed from <Citation kind="table" href="#">[[sales]]</Citation> by{' '}
          <Citation kind="column" href="#">[[sales.region]]</Citation>; the margin comes from{' '}
          <Citation kind="expr" href="#">[[gross_margin]]</Citation> over{' '}
          <Citation kind="join" href="#">[[sales_to_products]]</Citation>, as the Skill{' '}
          <Citation kind="context" href="#">[[Fiscal year rules]]</Citation> says.
        </p>
        <p>
          Not resolved yet: <Citation>[[orders]]</Citation>. Broken:{' '}
          <Citation state="broken" struck tooltip="not on this Branch">[[old_orders]]</Citation>, still judged{' '}
          <Citation state="broken">[[old_region]]</Citation>. Off the query surface:{' '}
          <Citation kind="table" state="inactive" href="#" tooltip="off the query surface (EXCLUDED, DEPRECATED)">[[legacy_sales]]</Citation>.
        </p>
      </Section>
    </>
  );
}
