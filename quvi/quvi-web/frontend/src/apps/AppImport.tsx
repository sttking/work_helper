import { useRef, useState } from 'react';
import { showAlert } from '../components/Toast';
import { t } from '../i18n';
import { navigate } from '../shell/router';
import { announceSessionsChanged, createSession, uploadAppFile } from '../session/api';
import { handOver } from '../session/chat/drafts';
import { describeFailure } from '../session/failure';
import { sessionPath } from '../session/SessionList';

/**
 * Brings an exported app, or a report exported as JSON, in from the list (QAP-C18). The screen only carries the file into a
 * new conversation's workspace — outside the attachment limits, which would refuse a large one — and asks the agent to import it;
 * `ImportApp` and its confirmation card do the rest, so the screen holds no import of its own.
 */
export function useAppFileImport() {
  const input = useRef<HTMLInputElement>(null);
  const [busy, setBusy] = useState(false);

  const bring = async (file: File) => {
    if (!file.name.toLowerCase().endsWith('.json')) {
      showAlert(t('apps.import.notJson'), 'error');
      return;
    }
    setBusy(true);
    try {
      const created = await createSession();
      const [placed] = await uploadAppFile(created.id, file);
      handOver(created.id, { files: [], firstMessage: t('apps.import.firstMessage', { file: placed?.name ?? file.name }) });
      announceSessionsChanged();
      navigate(sessionPath(created.id));
    } catch (e) {
      showAlert(describeFailure(e), 'error');
      setBusy(false);
    }
  };

  return {
    busy,
    open: () => input.current?.click(),
    // Hidden: the button beside it is what a keyboard reaches.
    field: (
      <input ref={input} type="file" accept=".json,application/json" hidden data-testid="apps-import-input"
        onChange={(e) => {
          const file = e.target.files?.[0];
          e.target.value = '';
          if (file) void bring(file);
        }} />
    ),
  };
}
