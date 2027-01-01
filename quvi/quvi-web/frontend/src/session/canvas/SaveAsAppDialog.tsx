import { useEffect, useState } from 'react';
import { t, type StringKey } from '../../i18n';
import { Alert } from '../../components/Alert';
import { fetchApp, fetchShareGroups, type ListedApp, type ShareGroup, type Visibility } from '../../apps';
import { Button } from '../../components/Button';
import { Checklist } from '../../components/Checklist';
import { FormGroup } from '../../components/FormGroup';
import { InfoTip } from '../../components/InfoTip';
import { Loading } from '../../components/Loading';
import { Modal } from '../../components/Modal';
import { Segmented } from '../../components/Segmented';
import { showAlert } from '../../components/Toast';
import { me } from '../../people/api';
import { ApiError, saveCanvasApp } from '../api';

// KEEP names no range: the app at the address stays as widely read as it is.
type Range = 'KEEP' | 'PERSONAL' | 'GROUPS' | 'ALL';

const SHARED_LABEL: Partial<Record<Visibility, StringKey>> = {
  USERS: 'apps.list.visibility.users',
  GROUPS: 'apps.list.visibility.groups',
  ALL: 'apps.list.visibility.all',
};

const LOOKUP_DEBOUNCE_MS = 300;

// An app's address is its name in the web address: 1-64 letters, digits, '_' or '-'.
const ADDRESS = /^[A-Za-z0-9_][A-Za-z0-9_-]{0,63}$/;

/** The name the page was written under, without folders and extension — what the person would call it. */
export function suggestedName(page: string): string {
  const file = page.split('/').pop() ?? page;
  const dot = file.lastIndexOf('.');
  return dot > 0 ? file.slice(0, dot) : file;
}

export function suggestedAddress(name: string): string {
  return name.trim().replace(/[^A-Za-z0-9_-]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 64);
}

/**
 * The Canvas's save control: asks for name, address and range (only the owner, picked Groups, or — to an operator — everyone; over a shared app of the person's, also the range it has), then saves through the same door the Orchestrator's SaveAsApp
 * uses. The press is the person's own decision, so there is no second question; a refusal stays in the window.
 */
export function SaveAsAppDialog({ sessionId, page, onClose }: { sessionId: string; page: string; onClose: () => void }) {
  const [name, setName] = useState(() => suggestedName(page));
  const [address, setAddress] = useState(() => suggestedAddress(suggestedName(page)));
  const [addressEdited, setAddressEdited] = useState(false);
  // The range the person pressed; null until they press one.
  const [chosen, setChosen] = useState<Range | null>(null);
  // What stands at the address: the app the person can open there, null for none, 'failed' when it could not be read.
  const [found, setFound] = useState<{ address: string; app: ListedApp | null | 'failed' } | null>(null);
  const [operator, setOperator] = useState(false);
  // The Groups the person may pick, read when they first choose GROUPS; null while reading, 'failed' when it could not be read.
  const [groups, setGroups] = useState<ShareGroup[] | 'failed' | null>(null);
  const [picked, setPicked] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);
  const [refusal, setRefusal] = useState<string | null>(null);

  // Only an operator opens an app to the whole deployment; whoever is not never sees the choice.
  useEffect(() => {
    let live = true;
    me().then((m) => { if (live) setOperator(m.roles.includes('UNIVERSE_ADMIN') || m.roles.includes('SYSTEM_ADMIN')); }, () => undefined);
    return () => { live = false; };
  }, []);

  useEffect(() => {
    if (!ADDRESS.test(address)) return;
    let live = true;
    const timer = setTimeout(() => {
      fetchApp(address).then((app) => { if (live) setFound({ address, app }); }, () => { if (live) setFound({ address, app: 'failed' }); });
    }, LOOKUP_DEBOUNCE_MS);
    return () => { live = false; clearTimeout(timer); };
  }, [address]);

  const standing = found?.address === address ? found.app : undefined;
  const sharedLabel = standing && standing !== 'failed' && standing.group === 'mine' && standing.visibility
    ? SHARED_LABEL[standing.visibility] : undefined;
  const keepLabel = sharedLabel ? t('canvas.save.range.keepShared', { range: t(sharedLabel) })
    : standing === 'failed' ? t('canvas.save.range.keep') : null;
  const range: Range = chosen !== null && (chosen !== 'KEEP' || keepLabel !== null) ? chosen : keepLabel !== null ? 'KEEP' : 'PERSONAL';

  useEffect(() => {
    if (range !== 'GROUPS' || groups !== null) return;
    let live = true;
    fetchShareGroups().then((items) => { if (live) setGroups(items); }, () => { if (live) setGroups('failed'); });
    return () => { live = false; };
  }, [range, groups]);

  // GROUPS with no Group picked would share to nobody — the save waits until one is picked.
  // Until the person presses a range, the save also waits to know what stands at the address: the range shown may yet turn to KEEP.
  const valid = name.trim() !== '' && ADDRESS.test(address) && (range !== 'GROUPS' || picked.length > 0)
    && (standing !== undefined || (chosen !== null && chosen !== 'KEEP'));

  async function save() {
    if (!valid || busy) return;
    setBusy(true);
    setRefusal(null);
    try {
      const saved = await saveCanvasApp(sessionId, {
        page, id: address, name: name.trim(), visibility: chosen === null || range === 'KEEP' ? undefined : range,
        ...(range === 'GROUPS' ? { sharedWithGroups: picked } : {}),
      });
      showAlert(t(saved.created ? 'canvas.save.done' : 'canvas.save.replaced', { name: saved.name }), 'success', undefined, { href: saved.address });
      if (saved.shareRefused) showAlert(t('canvas.save.shareRefused', { message: saved.shareRefused }), 'warning');
      if (saved.dataEndpoints?.length) showAlert(t('canvas.save.dataNotShared', { count: saved.dataEndpoints.length }), 'warning');
      onClose();
    } catch (e) {
      setRefusal(t('canvas.save.failed', { message: e instanceof ApiError || e instanceof Error ? e.message : String(e) }));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal open title={t('canvas.save.title')} onClose={onClose}
      message={refusal === null ? undefined : <Alert tone="error" compact data-testid="canvas-save-refused">{refusal}</Alert>}
      footer={(
        <>
          <Button variant="dark" size="sm" onClick={onClose}>{t('part.cancel')}</Button>
          <Button variant="primary" size="sm" busy={busy} disabled={!valid} onClick={() => void save()} data-testid="canvas-save-confirm">{t('part.save')}</Button>
        </>
      )}>
      <form className="form" noValidate onSubmit={(e) => { e.preventDefault(); void save(); }}>
        <FormGroup label={t('canvas.save.name')} htmlFor="canvas-save-name" required>
          <input id="canvas-save-name" maxLength={255} value={name} autoComplete="off" autoFocus data-testid="canvas-save-name"
            onChange={(e) => { setName(e.target.value); if (!addressEdited) setAddress(suggestedAddress(e.target.value)); }} />
        </FormGroup>
        <FormGroup label={t('canvas.save.address')} htmlFor="canvas-save-address" required
          error={address !== '' && !ADDRESS.test(address) ? t('canvas.save.address.invalid') : undefined}
          labelExtra={<InfoTip text={t('canvas.save.address.hint')} />}>
          <input id="canvas-save-address" maxLength={64} value={address} autoComplete="off" translate="no" data-testid="canvas-save-address"
            onChange={(e) => { setAddress(e.target.value); setAddressEdited(true); }} />
        </FormGroup>
        <FormGroup label={t('canvas.save.range')} labelExtra={<InfoTip text={t('canvas.save.range.hint')} />}>
          <Segmented<Range> wrap value={range} onChange={setChosen} aria-label={t('canvas.save.range')}
            options={[
              ...(keepLabel !== null ? [{ value: 'KEEP' as const, label: keepLabel, testId: 'canvas-save-keep' }] : []),
              { value: 'PERSONAL', label: t('canvas.save.range.personal'), testId: 'canvas-save-personal' },
              { value: 'GROUPS', label: t('canvas.save.range.groups'), testId: 'canvas-save-groups' },
              ...(operator ? [{ value: 'ALL' as const, label: t('canvas.save.range.all'), testId: 'canvas-save-all' }] : []),
            ]} />
          {range === 'PERSONAL' && <p className="settings-hint" data-testid="canvas-save-personal-note">{t('canvas.save.range.personalNote')}</p>}
        </FormGroup>
        {range === 'GROUPS' && (
          <FormGroup label={t('canvas.save.groups')} labelExtra={<InfoTip text={t('canvas.save.groups.hint')} />}>
            {groups === null ? <Loading />
              : groups === 'failed' ? <Alert tone="error" compact data-testid="canvas-save-groups-failed">{t('canvas.save.groups.loadFailed')}</Alert>
                : groups.length === 0 ? <p className="settings-hint" data-testid="canvas-save-groups-none">{t('canvas.save.groups.none')}</p>
                  : <Checklist aria-label={t('canvas.save.groups')} value={picked} onChange={setPicked}
                    items={groups.map((g) => ({ value: g.id, label: g.name, testId: `canvas-save-group-${g.id}` }))} />}
          </FormGroup>
        )}
      </form>
    </Modal>
  );
}
