import { useEffect, useState } from 'react';
import { Card } from '../components/Card';
import { Loading } from '../components/Loading';
import { Modal } from '../components/Modal';
import { SettingsFieldNote, SettingsFields } from '../components/SettingsField';
import { t } from '../i18n';
import { formatDateTime, useTimePrefs } from '../time';
import { AnnouncementError, getUpdates, type UpdateNote } from './api';

type State = { kind: 'loading' } | { kind: 'loaded'; notes: UpdateNote[] } | { kind: 'failed'; reason: string };

/**
 * The update history — Announcements of the groups an operator marked for it, latest first (web_quvi update-history.js).
 * Read only: what is collected is quring's to decide.
 */
export function UpdateHistoryModal({ onClose }: { onClose: () => void }) {
  const time = useTimePrefs();
  const [state, setState] = useState<State>({ kind: 'loading' });

  useEffect(() => {
    let live = true;
    getUpdates().then(
      (notes) => live && setState({ kind: 'loaded', notes }),
      (e: unknown) => live && setState({
        kind: 'failed',
        reason: e instanceof AnnouncementError && e.status !== undefined ? `HTTP ${e.status}` : t('chat.unreachable'),
      }),
    );
    return () => {
      live = false;
    };
  }, []);

  const when = (iso?: string) => {
    const ms = iso ? Date.parse(iso) : NaN;
    return Number.isNaN(ms) ? undefined : formatDateTime(ms, time);
  };

  return (
    <Modal open onClose={onClose} title={t('settings.updates.title')} size="lg" data-testid="update-history">
      {state.kind === 'loading' && <Loading />}
      {state.kind !== 'loading' && (
        <Card flush>
          <SettingsFields>
            {state.kind === 'failed' && <SettingsFieldNote meta={t('settings.updates.loadFailed', { reason: state.reason })} />}
            {state.kind === 'loaded' && state.notes.length === 0 && <SettingsFieldNote meta={t('settings.updates.empty')} />}
            {state.kind === 'loaded' && state.notes.map((n) => (
              <SettingsFieldNote key={n.id} className="update-history-row" meta={[when(n.startsAt), n.groupName].filter(Boolean).join(' · ')}>
                {n.message ?? ''}
              </SettingsFieldNote>
            ))}
          </SettingsFields>
        </Card>
      )}
    </Modal>
  );
}
