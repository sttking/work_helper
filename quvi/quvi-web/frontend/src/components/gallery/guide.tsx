import { useRef, useState, type CSSProperties, type ReactNode } from 'react';
import { AdminTable } from '../AdminTable';
import { FormGroup } from '../FormGroup';
import {
  IntegrationGuide, IntegrationGuideCode, IntegrationGuideList, IntegrationGuideState, IntegrationGuideSubtitle, IntegrationGuideValue,
  type IntegrationGuideSection,
} from '../IntegrationGuide';
import { ResizeHandle } from '../ResizeHandle';
import { StartGuide } from '../StartGuide';
import { StatusBadge } from '../StatusBadge';
import { VersionBar } from '../VersionBar';
import { Section } from './Section';

const noop = () => {};

// `contain: paint` makes the frame the containing block of a fixed overlay, so the guide window stays inside it.
function Stage({ height, children }: { height: number; children: ReactNode }) {
  const style: CSSProperties = { position: 'relative', contain: 'paint', height };
  return <div className="gallery-frame" style={style}>{children}</div>;
}

const SECTIONS: IntegrationGuideSection[] = [
  {
    id: 'now',
    title: 'What is set now',
    content: (
      <>
        <IntegrationGuideState rows={[
          { on: true, text: 'Screen sign-in — issuer https://auth.example.com/realms/acme' },
          { on: false, text: 'External issuer tokens — set the values in section 3 to turn it on' },
        ]} />
        <IntegrationGuideValue label="Redirect URI" values="https://quvi.example.com/login/oauth2/code/sso" />
        <IntegrationGuideValue label="Audiences" values={['quring-web', 'quvi-mcp']} />
        <IntegrationGuideValue label="Callback URL" values={null} />
      </>
    ),
  },
  {
    id: 'ids',
    title: 'Ids you keep',
    content: (
      <>
        <p>Every answer carries two ids. Keep both — the next call needs them.</p>
        <AdminTable inertRows className="integration-guide__table">
          <thead><tr><th>Field</th><th>What it is</th><th>When to send it back</th></tr></thead>
          <tbody>
            <tr><td><code>sessionId</code></td><td>One conversation, across questions</td><td>On a follow-up question in the same conversation</td></tr>
            <tr><td><code>workflowId</code></td><td>One answer</td><td>To fetch more rows of that answer or to stop it while it runs</td></tr>
          </tbody>
        </AdminTable>
        <IntegrationGuideList items={['A new conversation sends no sessionId.', 'An id older than 7 days is refused.']} />
        <IntegrationGuideCode>{'POST /v3/nl2sql\n{ "sessionId": "c0a8…77", "inputQuestion": "…" }'}</IntegrationGuideCode>
      </>
    ),
  },
  {
    id: 'config',
    title: 'Settings on the server',
    content: (
      <>
        <IntegrationGuideSubtitle>Screen sign-in</IntegrationGuideSubtitle>
        <IntegrationGuideCode>{'QUVI_OIDC_ISSUER_URI=https://auth.example.com/realms/acme\nQUVI_OIDC_CLIENT_ID=quring-web'}</IntegrationGuideCode>
        <IntegrationGuideList ordered items={['Register quvi as a client.', 'Put the values above in the server settings.', 'Restart the server.']} />
      </>
    ),
  },
  {
    id: 'check',
    title: 'Check before you go live',
    content: <IntegrationGuideList check items={['Sign in as user1', 'Ask one question', 'Sign out and in again']} />,
  },
];

function ResizeSample({ skip }: { skip?: boolean }) {
  const ref = useRef<HTMLTextAreaElement>(null);
  const [height, setHeight] = useState<number | null>(null);
  return (
    <FormGroup label={skip ? 'No handle (data-no-resize-handle)' : `Drag the bottom edge, double-click to fit${height ? ` — ${height}px` : ''}`}
      htmlFor={skip ? 'rh-skip' : 'rh-drag'}>
      <textarea ref={ref} id={skip ? 'rh-skip' : 'rh-drag'} className="form__textarea" rows={3}
        data-no-resize-handle={skip ? '' : undefined}
        defaultValue={'Monthly totals per region.\nRefreshed every night after the warehouse load.\nLate orders are folded in.\nReturns are kept apart.\nNot run yet for this month.'} />
      <ResizeHandle target={ref} onResize={setHeight} />
    </FormGroup>
  );
}

const BRANCHES = [
  { value: '', label: 'main' },
  { value: '12', label: 'draft-sales-metrics' },
  { value: '15', label: 'returns-rework-with-a-name-long-enough-to-be-cut-at-the-end-of-the-select' },
];

/** The version-bar specimen — every state of the `VersionBar` part. */
export function VersionBarSpecimen() {
  const [value, setValue] = useState('12');
  const onMain = value === '';
  return (
    <>
      <VersionBar options={BRANCHES} value={value} onChange={setValue}
        badge={onMain ? undefined : { tone: 'branch', label: 'Branch' }}
        onCopy={onMain ? undefined : noop} onRebase={onMain ? undefined : noop} onMerge={onMain ? undefined : noop} top />
      <VersionBar options={BRANCHES} value="" onChange={noop} badge={{ tone: 'deployed', label: 'Deployed' }} />
      <VersionBar options={BRANCHES} value="15" onChange={noop} badge={{ tone: 'branch', label: 'Branch' }} onCopy={noop} />
    </>
  );
}

export function GuideParts() {
  return (
    <>
      <Section name="start-guide">
        <StartGuide
          title="No recipients yet"
          sub="A notice goes out only when a channel, a recipient and its conditions are all in place."
          steps={[
            {
              title: 'Get a channel ready', desc: 'Mail or a webhook carries the notice.', done: true,
              state: <><StatusBadge tone="success">Mail on</StatusBadge> <span className="settings-hint">Any domain</span></>,
              link: { href: '#mail', label: 'Mail channel', onClick: (e) => e.preventDefault() },
            },
            { title: 'Create a recipient', desc: 'Who gets the notice, and by which channel.', action: { label: 'Create the first recipient', onClick: noop } },
            { title: 'Add conditions if needed', desc: 'Leave it empty to send every notice.', link: { href: '#guardrails', label: 'Before sending', onClick: (e) => e.preventDefault() } },
          ]}
        />
        <StartGuide
          title="No Eval Cases yet"
          sub="Write a question and the answer you expect, then run them all at once."
          steps={[
            { title: 'Create one', desc: 'One question with its expected answer.', action: { label: 'New Eval Case', href: '#new' } },
            { title: 'Upload many at once', desc: 'A sheet with one question per row.', action: { label: 'Bulk Upload', href: '#upload', variant: 'dark' } },
            { title: 'Run them', desc: 'Once there is an Eval Case, run it and see what changed.', later: true },
          ]}
          note="An Eval Case belongs to this Universe; others do not see it."
        />
      </Section>

      <Section name="integration-guide">
        <Stage height={560}>
          <IntegrationGuide inline open onClose={noop} title="Sign-in integration guide"
            lead="For the developer who connects the company sign-in to quvi. Values in this guide are this deployment's."
            sections={SECTIONS} />
        </Stage>
      </Section>

      <Section name="resize-handle">
        <ResizeSample />
        <ResizeSample skip />
      </Section>
    </>
  );
}
