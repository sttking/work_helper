import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { t } from '../../i18n';
import { Alert } from '../../components/Alert';
import { formatSize } from '../../components/AttachmentChip';
import { Button } from '../../components/Button';
import { Modal } from '../../components/Modal';
import { showAlert } from '../../components/Toast';
import type { AppFile, SaveOutcome } from '../../host/download';
import { listFiles } from '../api';
import { admit } from '../chat/attachments';
import { describeFailure } from '../failure';
import type { CanvasState } from './CanvasPane';

type Choice = 'new' | 'overwrite' | null;

interface Asking {
  file: AppFile;
  /** The conversation already has an attachment with this name. */
  taken: boolean;
  answer: (choice: Choice) => void;
}

/**
 * Saves a file the Canvas page made as an attachment of the conversation. The page's code cannot be told from the person's press
 * inside the frame, so every file is asked about in the console's own window; closing it, or another page taking the frame,
 * declines.
 */
export function useCanvasFileSaves(canvas: CanvasState, page: string): {
  save: (file: AppFile) => Promise<SaveOutcome>; dismiss: () => void; dialog: ReactNode;
} {
  const [asking, setAsking] = useState<Asking | null>(null);
  const open = useRef<Asking | null>(null);
  const now = useRef(canvas);
  now.current = canvas;

  const answer = useCallback((choice: Choice) => {
    const asked = open.current;
    open.current = null;
    setAsking(null);
    asked?.answer(choice);
  }, []);
  const dismiss = useCallback(() => answer(null), [answer]);
  useEffect(() => dismiss, [dismiss]);

  const save = useCallback(async (file: AppFile): Promise<SaveOutcome> => {
    const { sessionId, keepFile, attachmentLimits } = now.current;
    try {
      // The workspace keeps names in NFC.
      const name = file.name.normalize('NFC');
      const content = file.data ? new Uint8Array(file.data) : (file.text ?? '');
      const made = new File([content], name, { type: file.mimeType });
      const attached = (await listFiles(sessionId)).filter((f) => f.attached === true);
      const taken = attached.some((f) => f.name === name);
      // The limits before the question, so the person is not asked about a file that cannot be kept. The file it may replace is not
      // counted, and whether the model takes pictures is the server's to say.
      const { refused } = admit([made], attached.filter((f) => f.name !== name).map((f) => ({ name: f.name, size: f.size ?? undefined })), true, attachmentLimits);
      if (refused.length > 0) throw new Error(refused[0]);
      const choice = await new Promise<Choice>((resolve) => {
        open.current = { file: { ...file, name }, taken, answer: resolve };
        setAsking(open.current);
      });
      if (choice === null) return 'declined';
      const placed = await keepFile(made, choice === 'overwrite');
      showAlert(t('canvas.file.saved', { name: placed }), 'success');
      return 'saved';
    } catch (e) {
      showAlert(t('canvas.file.failed', { reason: describeFailure(e) }), 'error');
      throw e;
    }
  }, []);

  const dialog = asking && (
    <Modal open title={t('canvas.file.title')} onClose={dismiss}
      footer={(
        <>
          <Button variant="dark" size="sm" onClick={dismiss}>{t('part.cancel')}</Button>
          {asking.taken && (
            <Button variant="secondary" size="sm" onClick={() => answer('overwrite')} data-testid="canvas-file-overwrite">{t('canvas.file.overwrite')}</Button>
          )}
          <Button variant="primary" size="sm" onClick={() => answer('new')} data-testid="canvas-file-save">
            {t(asking.taken ? 'canvas.file.saveNew' : 'part.save')}
          </Button>
        </>
      )}>
      <p>{t('canvas.file.asks', { page: page.split('/').pop() ?? '' })}</p>
      <p data-testid="canvas-file-name"><strong>{asking.file.name}</strong> · {formatSize(asking.file.bytes)}</p>
      {asking.taken && <Alert tone="warning" compact data-testid="canvas-file-taken">{t('canvas.file.taken')}</Alert>}
    </Modal>
  );
  return { save, dismiss, dialog };
}
