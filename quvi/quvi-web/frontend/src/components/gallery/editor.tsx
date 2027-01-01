import { useState } from 'react';
import { CodeEditor } from '../CodeEditor';
import { Section } from './Section';

const SQL = 'SELECT region, SUM(amount) AS sales\nFROM sales\nWHERE sold_at >= DATE \'2026-01-01\'\nGROUP BY region\nORDER BY sales DESC';
const YAML = 'name: Sales by month\nmetrics:\n  - sales\n  - margin\n';

export function EditorParts() {
  const [sql, setSql] = useState(SQL);
  return (
    <Section name="code-editor">
      <div className="gallery-row" style={{ alignItems: 'flex-start' }}>
        <div style={{ flex: '1 1 26rem' }}>
          <CodeEditor variant="field" language="sql" value={sql} onChange={setSql} height={140} ariaLabel="SQL" />
        </div>
        <div style={{ flex: '1 1 26rem' }}>
          <CodeEditor variant="sql" language="sql" value={sql} onChange={setSql} height={140} ariaLabel="SQL" />
        </div>
        <div style={{ flex: '1 1 26rem' }}>
          <CodeEditor variant="field" language="yml" value={YAML} readOnly wrap={false} height={140} ariaLabel="YAML" />
        </div>
      </div>
    </Section>
  );
}
