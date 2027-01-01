import type { CSSProperties, ReactNode } from 'react';
import { Alert, AlertIcon, type AlertTone } from '../Alert';
import { Button } from '../Button';
import { CallLines } from '../CallLines';
import { ConfirmDialogView } from '../ConfirmDialog';
import { DetailAnswer, DetailMeta, DetailPanel, DetailText, DetailThread } from '../DetailPanel';
import { InfoTip, InfoTipHead } from '../InfoTip';
import { Loading, LoadFailed, LoadingRow } from '../Loading';
import { Menu, type MenuEntry } from '../Menu';
import { Modal } from '../Modal';
import { SecretInputDialogView } from '../SecretInputDialog';
import { Toast, ToastStack, type ToastType } from '../Toast';
import { Section } from './Section';

const noop = () => {};

// `contain: paint` makes the frame the containing block of a fixed overlay, so a scrim or a toast stack stays inside it.
function Stage({ height, children }: { height: number; children: ReactNode }) {
  const style: CSSProperties = { position: 'relative', contain: 'paint', height, flex: '1 1 26rem' };
  return <div className="gallery-frame" style={style}>{children}</div>;
}

const ITEMS: MenuEntry[] = [
  { label: 'Edit', onSelect: noop },
  { label: 'Duplicate', desc: 'Copies the rules, not the history', onSelect: noop },
  { label: 'Export', disabled: true, tooltip: 'Nothing to export yet', onSelect: noop },
  'divider',
  { label: 'Delete', danger: true, onSelect: noop },
];

const TONES: AlertTone[] = ['success', 'error', 'failure', 'warning', 'info', 'neutral'];
const TOASTS: Array<[ToastType, string]> = [
  ['success', 'Saved Sales by month.'],
  ['info', 'The index is being rebuilt in the background.'],
  ['warning', 'Two rows were skipped because the region was empty.'],
  ['error', 'Could not save: the name is already used by another Data Endpoint in this Universe.'],
];

export function LayerParts() {
  return (
    <>
      <Section name="modal">
        <div className="gallery-row">
          <Stage height={360}>
            <Modal inline open scroll onClose={noop} title="Edit Sales by month"
              footerLeft={<Button variant="danger" size="sm">Delete</Button>}
              footer={<><Button variant="dark" size="sm">Cancel</Button><Button variant="primary" size="sm">Save</Button></>}>
              <div className="modal__field">
                <label className="modal__label" htmlFor="gallery-modal-name">Name</label>
                <input id="gallery-modal-name" className="form__input" defaultValue="Sales by month" />
              </div>
              <div className="modal__field modal__field--checkbox">
                <input id="gallery-modal-share" type="checkbox" defaultChecked />
                <label className="modal__label" htmlFor="gallery-modal-share">Share with user1</label>
              </div>
            </Modal>
          </Stage>
          <Stage height={360}>
            <Modal inline open sheet onClose={noop} title="Sheet (a choice on a phone)">
              <p>Rises from the bottom edge at the full width.</p>
            </Modal>
          </Stage>
          <Stage height={360}>
            <Modal inline open scroll app size="lg" onClose={noop} title="Preview (app)"
              footer={<Button variant="primary" size="sm">Done</Button>}>
              <p>Monthly totals per region for Acme, refreshed every night.</p>
            </Modal>
          </Stage>
        </div>
        <Stage height={260}>
          <Modal inline open scroll onClose={noop} title="Edit model" message="The connection test passed" messageTone="success"
            footerLeft={<Button variant="secondary" size="sm">Test</Button>}
            footer={<><Button variant="dark" size="sm">Cancel</Button><Button variant="primary" size="sm">Save</Button></>}>
            <p>Monthly totals per region for Acme, refreshed every night.</p>
          </Modal>
        </Stage>
        <Stage height={260}>
          <Modal inline open scroll onClose={noop} title="New User" message="Create failed: the ID is already taken"
            footer={<><Button variant="dark" size="sm">Cancel</Button><Button variant="primary" size="sm">Confirm</Button></>}>
            <div className="form__group">
              <label className="form__label" htmlFor="gallery-modal-id">User ID</label>
              <input id="gallery-modal-id" defaultValue="user1" />
            </div>
          </Modal>
        </Stage>
        <Stage height={260}>
          <Modal inline open medium onClose={noop} title="Page-scroll modal (no --scroll)">
            <p>The page scrolls, not the body.</p>
          </Modal>
        </Stage>
        <Stage height={220}>
          <Modal inline open pinned closable={false} onClose={noop} title="Pinned, not closable (no drag handle, no ×)"
            footerLeft={<Button variant="dark" size="sm">Sign out</Button>} footer={<Button variant="primary" size="sm">Confirm</Button>}>
            <p>A choice made before the page behind is used.</p>
          </Modal>
        </Stage>
      </Section>

      <Section name="confirm-dialog">
        <div className="gallery-row">
          <Stage height={240}>
            <ConfirmDialogView inline message="Publish the draft to every member of the Universe?" onConfirm={noop} onCancel={noop} />
          </Stage>
          <Stage height={240}>
            <ConfirmDialogView inline danger title="Delete" confirmLabel="Delete" message={'Delete Sales by month?\nThis cannot be undone.'}
              onConfirm={noop} onCancel={noop} />
          </Stage>
          <Stage height={360}>
            <ConfirmDialogView inline title="Notes wants to run this" confirmLabel="Approve" cancelLabel="Reject" onConfirm={noop} onCancel={noop}
              message={<CallLines head="SaveThing (notes)" lines={['title: July', `text: ${'A long note. '.repeat(40)}`,
                ...Array.from({ length: 24 }, (_, i) => `field${i + 1}: value`)]} />} />
          </Stage>
          <Stage height={240}>
            <ConfirmDialogView inline title="Notes wants to run this" confirmLabel="Approve" cancelLabel="Reject" onConfirm={noop} onCancel={noop}
              until={Date.UTC(2027, 0, 4, 5, 30)} message={<CallLines head="SaveThing (notes)" lines={['title: July']} />} />
          </Stage>
          <Stage height={240}>
            <ConfirmDialogView inline expired title="Notes wants to run this" onConfirm={noop} onCancel={noop}
              until={Date.UTC(2027, 0, 4, 5, 30)} message={<CallLines head="SaveThing (notes)" lines={['title: July']} />} />
          </Stage>
        </div>
      </Section>

      <Section name="secret-input-dialog">
        <Stage height={300}>
          <SecretInputDialogView inline field="password" target="Sales DB" onDone={noop} />
        </Stage>
      </Section>

      <Section name="toast">
        <Stage height={480}>
          <ToastStack>
            <Toast type="info" icon="micOff" urgent message="Voice was cut off" detail="Turn it on again to go on with the talk" action={{ label: 'Turn on again', onPress: noop }} onClose={noop} />
            <Toast type="info" message="user1 mentioned you" href="#toast" onClose={noop} onOpen={noop} />
            {TOASTS.map(([type, message]) => <Toast key={type} type={type} message={message} onClose={noop} />)}
          </ToastStack>
        </Stage>
      </Section>

      <Section name="menu">
        <div className="gallery-row" style={{ alignItems: 'flex-start', height: '14rem', gap: '12rem' }}>
          <Menu defaultOpen alignStart label="Add" items={ITEMS} />
          <Menu items={ITEMS} />
          <Menu defaultOpen size="xs" items={ITEMS} />
          <Menu icon="plus" label="Create" variant="primary" items={ITEMS} />
          <Menu defaultOpen icon="more" label="Rows" size="xs" items={[3, 5, 8].map((n) => ({ label: `${n} rows`, checked: n === 5, onSelect: noop }))} />
        </div>
      </Section>

      <Section name="tooltip">
        <div className="gallery-row" style={{ padding: '2.5rem 6rem', gap: '9rem' }}>
          <Button variant="dark" size="sm" data-tooltip="Refresh" data-tooltip-open="">top</Button>
          <Button variant="dark" size="sm" data-tooltip="Refresh" data-tooltip-pos="bottom" data-tooltip-open="">bottom</Button>
          <Button variant="dark" size="sm" data-tooltip="Refresh" data-tooltip-pos="left" data-tooltip-open="">left</Button>
          <Button variant="dark" size="sm" data-tooltip="Refresh" data-tooltip-pos="right" data-tooltip-open="">right</Button>
        </div>
      </Section>

      <Section name="detail-panel">
        <DetailPanel title="Details">
          <DetailMeta items={[
            { label: 'Session ID', value: '7f3c2a90-5b1e-4d7a-9c11-2e8f0b6a4d13' },
            { label: 'User ID', value: 'user1' },
            { label: 'Created', value: '2026-12-01 09:14:03' },
          ]} />
        </DetailPanel>
        <DetailPanel title="Question">
          <DetailText>{'SELECT region, SUM(amount)\nFROM sales\nGROUP BY region'}</DetailText>
        </DetailPanel>
        <DetailPanel title="Note">
          <DetailText empty>No note</DetailText>
        </DetailPanel>
        <DetailPanel title="Activity">
          <DetailThread entries={[
            { who: 'user2', when: '09:20:11', body: 'The March total looks low for Acme.' },
            { operator: true, who: 'user1', when: '10:02:45', body: 'Late orders were missing; it is fixed now.' },
          ]} />
          <DetailAnswer short placeholder="Reply" actions={<Button variant="primary" size="sm">Send</Button>} />
        </DetailPanel>
      </Section>

      <Section name="alert">
        {TONES.map((tone) => <Alert key={tone} tone={tone}>{`alert--${tone}: Connected to the database.`}</Alert>)}
        <div className="gallery-row">
          <Button variant="dark" size="sm">Test connection</Button>
          <Alert tone="success" compact>Connected in 120 ms<span className="alert__note">for user1</span></Alert>
          <Alert tone="neutral" compact>Cancelled</Alert>
        </div>
        <Alert tone="error" onClose={noop}>Could not save the rule.</Alert>
        <div className="alert alert--warning alert--stacked">
          <AlertIcon tone="warning" />
          <div className="alert__line">The address has another shape.<Button variant="dark" size="sm">Use that shape</Button></div>
          <div className="alert alert--error alert--joined">Could not connect to that address.</div>
        </div>
        <Alert tone="warning" onClose={noop} summary="2 rows were skipped"
          detail={[{ row: 'Row 4', message: 'Region is empty' }, { row: 'Row 9', message: 'Amount is not a number' }]} />
      </Section>

      <Section name="info-tip">
        <div className="gallery-row" style={{ paddingBottom: '5rem' }}>
          <InfoTipHead><strong>Join columns</strong><InfoTip defaultOpen text={'Columns that link the two tables.\nLeave it empty to let me find them.'} /></InfoTipHead>
        </div>
        <InfoTipHead>
          <span>Example</span>
          <InfoTip>For example <code>BR.BR_CD, ACCT.L_CD</code></InfoTip>
        </InfoTipHead>
      </Section>

      <Section name="loading">
        <Loading />
        <Loading running />
        <Loading center />
        <Loading text="Collecting 3/10…" />
        <div>Total <Loading inline /> items</div>
        <table className="admin-table">
          <tbody><LoadingRow colSpan={3} /></tbody>
        </table>
        <LoadFailed detail="the server did not answer" />
      </Section>
    </>
  );
}
