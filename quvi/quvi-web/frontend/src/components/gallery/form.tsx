import { useState } from 'react';
import { AdminForm, AdminFormActions, AdminFormBar, AdminFormBody, AdminFormPanel } from '../AdminForm';
import { Button, type ButtonSize, type ButtonVariant } from '../Button';
import { Checklist } from '../Checklist';
import { ChoiceButtons, ChoiceList, ChoicePicks } from '../ChoiceList';
import { FormGroup } from '../FormGroup';
import { Icon } from '../Icon';
import { InfoTip } from '../InfoTip';
import { LinkButton } from '../LinkButton';
import { Segmented } from '../Segmented';
import { SettingsField, SettingsFieldNote, SettingsFields, SettingsFieldsGroup, SettingsFieldSub } from '../SettingsField';
import { Tabs, tabPanelProps } from '../Tabs';
import { PeopleInput } from '../PeopleInput';
import { TagsInput } from '../TagsInput';
import { Toggle } from '../Toggle';
import { Upload } from '../Upload';
import { Section } from './Section';

const VARIANTS: ButtonVariant[] = ['primary', 'secondary', 'danger', 'dark', 'ghost', 'icon', 'dashed'];
const SIZES: ButtonSize[] = ['xs', 'sm', 'md', 'lg'];

const PEOPLE = [{ id: 'user1', name: 'User One' }, { id: 'user2', name: 'User Two' }, { id: 'user3', name: 'User Three' },
  { id: 'gildong.hong@example.com', name: 'Gildong Hong' }, { id: 'gildong.hong.personal.account@mail.example.org', name: 'Gildong Hong' }];

const COLUMNS = [
  { value: 'region', label: 'Region' },
  { value: 'month', label: 'Month' },
  { value: 'sales', label: 'Sales' },
  { value: 'orders', label: 'Orders' },
  { value: 'margin', label: 'Gross margin', disabled: true },
];

const TOOLS = [
  { name: 'Data', items: [
    { value: 'ask', label: 'AskQuestion', description: 'Hands a question to an agent and returns its answer.' },
    { value: 'sql', label: 'RunQuery', description: 'Runs a query the caller wrote, under the caller’s own access.' },
    { value: 'schema', label: 'DescribeTable', description: 'Columns of one table.' },
  ] },
  { name: 'Files', items: [
    { value: 'read', label: 'ReadFile', description: 'Reads an attached file.' },
    { value: 'write', label: 'WriteFile', description: 'Writes a file for the person to download.', disabled: true, note: 'IdP' },
  ] },
];

function Buttons() {
  return (
    <>
      {VARIANTS.map((variant) => (
        <div key={variant} className="gallery-row">
          {SIZES.map((size) => <Button key={size} variant={variant} size={size}>{variant} {size}</Button>)}
          <Button variant={variant} size="sm" square aria-label="Refresh" data-tooltip="Refresh"><Icon name="refresh" /></Button>
        </div>
      ))}
      <div className="gallery-row">
        <Button variant="primary" size="sm" disabled>Disabled</Button>
        <Button variant="dark" size="sm" disabled>Disabled</Button>
        <Button variant="primary" size="sm" busy>Save</Button>
        <Button variant="dark" size="sm" busy><Icon name="download" />Download</Button>
        <Button variant="danger" size="xs" busy>Delete</Button>
      </div>
      <Button variant="primary" size="md" full>Full width</Button>
    </>
  );
}

function FormSample() {
  const [period, setPeriod] = useState<'on' | 'off'>('on');
  const [columns, setColumns] = useState(['region', 'sales']);
  const [chips, setChips] = useState(['month']);
  const [tools, setTools] = useState(['ask', 'schema']);
  const [mails, setMails] = useState(['user1@example.com', 'user2@example.com']);
  const [people, setPeople] = useState(PEOPLE.slice(0, 2));
  return (
    <form className="form" style={{ maxWidth: '32rem' }} onSubmit={(e) => e.preventDefault()}>
      <FormGroup label="Name" htmlFor="g-name" required>
        <input id="g-name" required placeholder="Sales by month" />
      </FormGroup>
      <FormGroup label="Owner" htmlFor="g-owner" labelExtra={<InfoTip text="Leave empty to keep the current owner." />}>
        <input id="g-owner" className="form__input" defaultValue="user1" />
      </FormGroup>
      <FormGroup label="Source" htmlFor="g-source" hint="Only sources you can read are listed.">
        <select id="g-source" defaultValue="b">
          <option value="a">Warehouse</option>
          <option value="b">Acme orders</option>
        </select>
      </FormGroup>
      <FormGroup label="Disabled" htmlFor="g-disabled">
        <input id="g-disabled" disabled defaultValue="Read only value" />
      </FormGroup>
      <FormGroup label="Description" htmlFor="g-desc">
        <textarea id="g-desc" className="form__textarea" rows={3} defaultValue="Monthly totals per region." />
      </FormGroup>
      <FormGroup label="Refresh nightly" inline>
        <Segmented aria-label="Refresh nightly" sm value={period} onChange={setPeriod}
          options={[{ value: 'on', label: 'On' }, { value: 'off', label: 'Off' }]} />
      </FormGroup>
      <FormGroup label="Address">
        <div className="form__static"><code>https://quvi.example.com/api</code><Button variant="dark" size="xs">Copy</Button></div>
      </FormGroup>
      <FormGroup label="Columns">
        <Checklist aria-label="Columns" items={COLUMNS} value={columns} onChange={setColumns} />
      </FormGroup>
      <FormGroup label="Columns (chips)">
        <Checklist aria-label="Columns" chips items={COLUMNS} value={chips} onChange={setChips} />
      </FormGroup>
      <FormGroup label="Tools">
        <Checklist aria-label="Tools" groups={TOOLS} value={tools} onChange={setTools} />
      </FormGroup>
      <FormGroup label="Recipients" htmlFor="g-mails">
        <TagsInput id="g-mails" value={mails} onChange={setMails} placeholder="name@example.com" />
      </FormGroup>
      <FormGroup label="People" htmlFor="g-people">
        <PeopleInput id="g-people" value={people} onChange={setPeople} find={async (words) => PEOPLE.filter((p) => p.name.toLowerCase().includes(words.toLowerCase()))} />
      </FormGroup>
      <FormGroup label="People (first field of a screen)" htmlFor="g-people-large">
        <PeopleInput id="g-people-large" large value={people} onChange={setPeople} find={async (words) => PEOPLE.filter((p) => p.name.toLowerCase().includes(words.toLowerCase()))} />
      </FormGroup>
      <FormGroup label="Recipients (disabled)">
        <TagsInput value={['user3@example.com']} onChange={() => undefined} disabled />
      </FormGroup>
      <div className="form__actions">
        <Button variant="dark" size="sm">Cancel</Button>
        <Button variant="primary" size="sm" type="submit">Save</Button>
      </div>
    </form>
  );
}

function SettingsCard() {
  const [on, setOn] = useState(true);
  const [audit, setAudit] = useState(false);
  const [mails, setMails] = useState(['user1@example.com']);
  const [sub, setSub] = useState(true);
  return (
    <div className="card">
      <SettingsFields>
        <SettingsField label="Collect answers" htmlFor="s-collect" desc={on ? 'On' : 'Off'} switch
          control={<Toggle id="s-collect" checked={on} onChange={setOn} />} />
        <SettingsField label="Keep for" htmlFor="s-keep" off={!on} desc="Applies once collecting is on."
          control={<input id="s-keep" className="settings-input" defaultValue="30 days" />} />
        <SettingsField label="Model" htmlFor="s-model" labelExtra={<InfoTip text="Leave empty to use the product default." />}
          control={(
            <select id="s-model" className="settings-input" defaultValue="b">
              <option value="a">Small</option>
              <option value="b">Large</option>
            </select>
          )} />
        <SettingsField label="Audit Log" htmlFor="s-audit" switch control={<Toggle id="s-audit" checked={audit} onChange={setAudit} />} />
        <SettingsField label="Notify" htmlFor="s-notify" stacked
          control={<TagsInput id="s-notify" value={mails} onChange={setMails} placeholder="name@example.com" />} />
        <SettingsField label="Password" switch control={(
          <Button variant="secondary" size="sm" aria-expanded={sub} onClick={() => setSub(!sub)}>Change password</Button>
        )} />
        {sub && (
          <SettingsFieldSub onSubmit={(e) => e.preventDefault()}>
            <label className="settings-field__sub-label" htmlFor="s-sub-current">Current password</label>
            <input id="s-sub-current" className="settings-input" type="password" />
            <div className="settings-field__sub-actions">
              <Button variant="secondary" size="sm" onClick={() => setSub(false)}>Cancel</Button>
              <Button variant="primary" size="sm" type="submit">Change</Button>
            </div>
          </SettingsFieldSub>
        )}
        <SettingsFieldNote meta="2026-12-10 10:00 · Release notes">{'Answers now show the SQL folded.\nCharts can be copied as images.'}</SettingsFieldNote>
      </SettingsFields>
    </div>
  );
}

function AdminFormSample() {
  const [tab, setTab] = useState<'general' | 'llm'>('general');
  return (
    <div className="gallery-frame">
      <AdminForm style={{ flex: 1 }}>
        <AdminFormBar note="Universe: Sales" actions={<Button variant="primary" size="sm">Save</Button>}>
          <Tabs aria-label="Settings" idPrefix="g-af" value={tab} onChange={setTab}
            tabs={[{ id: 'general', label: 'General' }, { id: 'llm', label: 'LLM' }]} />
        </AdminFormBar>
        <AdminFormBody {...tabPanelProps('g-af', tab)}>
          <AdminFormPanel>
            <h3 className="settings-title">General</h3>
            <SettingsCard />
            <AdminFormActions>
              <Button variant="dark" size="sm">Test connection</Button>
            </AdminFormActions>
          </AdminFormPanel>
        </AdminFormBody>
      </AdminForm>
    </div>
  );
}

export function FormParts() {
  const [seg, setSeg] = useState('7d');
  const [verdict, setVerdict] = useState('all');
  const [choice, setChoice] = useState<'agent' | 'schedule' | 'webhook' | 'mail'>('schedule');
  const [picks, setPicks] = useState<string[]>(['Shipped']);
  const [multiPicks, setMultiPicks] = useState<string[]>([]);
  const [rowChoice, setRowChoice] = useState<'csv' | 'xlsx' | 'json'>('csv');
  const [tab, setTab] = useState<'tables' | 'metrics' | 'joins'>('tables');
  const [smTab, setSmTab] = useState<'sql' | 'result'>('sql');
  const [toggles, setToggles] = useState({ a: true, b: false, c: true });
  const [picked, setPicked] = useState('');
  const [beside, setBeside] = useState(true);

  const periods = [{ value: '1d', label: '1 day' }, { value: '7d', label: '7 days' }, { value: '30d', label: '30 days' }];
  const verdicts = [
    { value: 'all', label: 'All', count: 128 }, { value: 'passed', label: 'Passed', count: 96 },
    { value: 'failed', label: 'Failed', count: 12 }, { value: 'held', label: 'On hold', count: null },
    { value: 'skipped', label: 'Skipped', count: 3 }, { value: 'error', label: 'Error', count: 0 },
    { value: 'new', label: 'Not run', count: 17 },
  ];

  return (
    <>
      <Section name="button"><Buttons /></Section>

      <Section name="link-button">
        <p>The answer used 3 tables — <LinkButton>show the SQL</LinkButton>.</p>
      </Section>

      <Section name="form"><FormSample /></Section>

      <Section name="admin-form"><AdminFormSample /></Section>

      <Section name="settings-field">
        <div style={{ maxWidth: '45rem' }}><SettingsCard /></div>
        <div className="card" style={{ maxWidth: '45rem' }}>
          <SettingsFields beside>
            <SettingsFieldsGroup title="Connection" actions={<Button variant="dark" size="xs">Test connection</Button>}>
              <SettingsField label="Address" htmlFor="b-url" fill
                control={<input id="b-url" className="settings-input" defaultValue="https://llm.example.com/v1" />} />
              <SettingsField label="Timeout (s)" htmlFor="b-timeout" short
                control={<input id="b-timeout" className="settings-input" defaultValue="60" />} />
            </SettingsFieldsGroup>
            <SettingsFieldsGroup title="Generation">
              <SettingsField label="Stream answers" htmlFor="b-stream" switch
                control={<Toggle id="b-stream" checked={beside} onChange={setBeside} />} />
              <SettingsField label="Max tokens" htmlFor="b-max" short off={!beside}
                control={<input id="b-max" className="settings-input" defaultValue="4096" />} />
            </SettingsFieldsGroup>
          </SettingsFields>
        </div>
        <div className="card" style={{ maxWidth: '45rem' }}>
          <SettingsFields wideControl>
            <SettingsField label="Who can edit" htmlFor="w-role"
              control={(
                <select id="w-role" className="settings-input" defaultValue="b">
                  <option value="a">Viewer</option>
                  <option value="b">Universe Admin · System Admin</option>
                </select>
              )} />
          </SettingsFields>
        </div>
      </Section>

      <Section name="settings-grid">
        <div className="card" style={{ maxWidth: '45rem', padding: '1rem' }}>
          <h3 className="settings-title">Token limits</h3>
          <p className="settings-hint">Counted per conversation.</p>
          <table className="settings-table">
            <tbody>
              <tr><th>Prompt</th><td>12,000</td></tr>
              <tr><th>Answer</th><td>4,000</td></tr>
            </tbody>
          </table>
          <h3 className="settings-title settings-title--bar" style={{ marginTop: '1.5rem' }}>
            Headers <span className="settings-title__aside">2 set</span>
            <span className="settings-title__end"><Button variant="dark" size="xs">Add</Button></span>
          </h3>
          <table className="settings-table settings-table--inputs">
            <tbody>
              <tr>
                <th>Name</th>
                <td className="settings-table__fill"><input className="settings-input" defaultValue="X-Team" /></td>
                <td><select className="settings-input" defaultValue="a"><option value="a">Plain</option><option value="b">Secret</option></select></td>
                <td className="settings-table__fill--narrow"><input className="settings-input" placeholder="Default" /></td>
              </tr>
            </tbody>
          </table>
          <h3 className="settings-title" style={{ marginTop: '1.5rem' }}>Off (depends on a switch that is off)</h3>
          <table className="settings-table settings-table--inputs settings-table--off">
            <tbody>
              <tr><th>Retries</th><td className="settings-table__fill"><input className="settings-input" defaultValue="3" /></td></tr>
            </tbody>
          </table>
          <h3 className="settings-title" style={{ marginTop: '1.5rem' }}>Notes</h3>
          <textarea className="settings-input settings-input--multiline" defaultValue="Multi-line text" />
          <input className="settings-input" disabled defaultValue="Disabled" style={{ marginTop: '0.5rem' }} />
        </div>
      </Section>

      <Section name="toggle">
        <div className="gallery-row">
          <Toggle aria-label="Plain on" checked={toggles.a} onChange={(a) => setToggles({ ...toggles, a })} />
          <Toggle aria-label="Plain off" checked={toggles.b} onChange={(b) => setToggles({ ...toggles, b })} />
          <Toggle label="Auto refresh" checked={toggles.c} onChange={(c) => setToggles({ ...toggles, c })} />
          <Toggle label="Signals only" mini checked={toggles.b} onChange={(b) => setToggles({ ...toggles, b })} />
          <Toggle label="Disabled on" mini disabled checked onChange={() => undefined} />
          <Toggle label="Disabled off" mini disabled checked={false} onChange={() => undefined} />
        </div>
      </Section>

      <Section name="segmented">
        <div className="gallery-row">
          <Segmented aria-label="Period" options={periods} value={seg} onChange={setSeg} />
          <Segmented aria-label="Period" sm options={periods} value={seg} onChange={setSeg} />
          <Segmented aria-label="Period (links)" value="7d"
            options={periods.map((p) => ({ ...p, href: `?part=segmented&period=${p.value}` }))} />
        </div>
        <div style={{ maxWidth: '30rem' }}>
          <Segmented aria-label="Verdict" wrap options={verdicts} value={verdict} onChange={setVerdict} />
        </div>
        <Segmented aria-label="Period (full)" full options={periods.map((p, i) => ({ ...p, count: i === 0 ? null : i * 4 }))} value={seg} onChange={setSeg} />
      </Section>

      <Section name="choice-list">
        <div style={{ maxWidth: '32rem' }}>
          <ChoiceList aria-label="What starts the turn" value={choice} onChange={setChoice} options={[
            { value: 'agent', title: 'A question', meta: 'Someone asks in the chat.' },
            { value: 'schedule', title: 'A schedule', meta: 'Runs at a set time.',
              more: <FormGroup label="Every" htmlFor="c-cron"><input id="c-cron" defaultValue="Monday 09:00" /></FormGroup> },
            { value: 'webhook', title: 'A webhook', meta: 'An outside system calls an address.' },
            { value: 'mail', title: 'A mail', meta: 'Not available — no mailbox is set up on this deployment.', disabled: true },
          ]} />
        </div>
        <ChoiceList aria-label="Format" row value={rowChoice} onChange={setRowChoice} options={[
          { value: 'csv', title: 'CSV', meta: 'Plain text' },
          { value: 'xlsx', title: 'Excel', meta: 'One sheet' },
          { value: 'json', title: 'JSON', meta: 'Rows as objects' },
        ]} />
        <div style={{ maxWidth: '32rem' }}>
          <ChoiceList aria-label="One of my apps" framed value={rowChoice} onChange={setRowChoice} options={[
            { value: 'csv', title: 'Weekly orders', meta: 'Changed today' },
            { value: 'xlsx', title: 'Low stock', meta: 'Changed Dec 22' },
          ]} />
        </div>
        <div style={{ maxWidth: '32rem' }}>
          <ChoicePicks aria-label="Pick one, key hints" value={picks} onChange={setPicks} options={[
            { value: 'Shipped', title: 'Shipped', meta: 'The order left the warehouse.', hotkey: '1' },
            { value: 'Cancelled', title: 'Cancelled', hotkey: '2' },
          ]} />
          <ChoicePicks multiple aria-label="Pick all that apply" value={multiPicks} onChange={setMultiPicks} options={[
            { value: 'a', title: 'Region', hotkey: '1' },
            { value: 'b', title: 'Branch', hotkey: '2' },
          ]} />
          <ChoiceButtons aria-label="Answer with one press" onPress={() => undefined} options={[
            { value: 'keep', title: 'Keep', meta: 'Filled in beforehand', suggested: true },
            { value: 'later', title: 'Later', meta: 'Ask again tomorrow' },
            { value: 'delete', title: 'Delete', meta: 'Cannot be undone', danger: true },
          ]} />
          <ChoiceButtons aria-label="The answer on its way" onPress={() => undefined} disabled pressed="keep" options={[
            { value: 'keep', title: 'Keep' }, { value: 'delete', title: 'Delete', danger: true },
          ]} />
        </div>
      </Section>

      <Section name="upload">
        <Upload accept=".csv,.xlsx" subtitle="CSV or Excel, up to 20MB" onFile={(f) => setPicked(f.name)} />
        <Upload className="upload--dragover" subtitle="While a file is dragged over" onFile={() => undefined} />
        <Upload directory subtitle="A whole folder (directory)" onFiles={(files) => setPicked(`${files.length} files`)} />
        {picked && <p className="settings-hint">Picked: {picked}</p>}
      </Section>

      <Section name="tabs">
        <Tabs aria-label="Semantic Layer" value={tab} onChange={setTab}
          tabs={[{ id: 'tables', label: 'Tables', count: 24 }, { id: 'metrics', label: 'Metrics', count: 8 }, { id: 'joins', label: 'Joins' }]} />
        <Tabs aria-label="Semantic Layer" head headClassName="gallery-row" value={tab} onChange={setTab}
          tabs={[{ id: 'tables', label: 'Tables' }, { id: 'metrics', label: 'Metrics' }]}
          actions={<span className="gallery-row" style={{ marginLeft: 'auto' }}>
            <Button variant="dark" size="sm">Import</Button><Button variant="primary" size="sm">Add</Button>
          </span>} />
        <Tabs aria-label="Result" sm value={smTab} onChange={setSmTab}
          tabs={[{ id: 'sql', label: 'SQL' }, { id: 'result', label: 'Result', count: 120 }]} />
        <Tabs aria-label="Semantic Layer (pill)" pill value={tab} onChange={setTab}
          tabs={[{ id: 'tables', label: 'Tables' }, { id: 'metrics', label: 'Metrics' }]} />
      </Section>
    </>
  );
}
