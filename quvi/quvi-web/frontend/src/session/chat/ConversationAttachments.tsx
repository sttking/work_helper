import { useState } from 'react';
import { AdminTable, AdminTableEmpty } from '../../components/AdminTable';
import { formatSize } from '../../components/AttachmentChip';
import { Button } from '../../components/Button';
import { Modal } from '../../components/Modal';
import { t } from '../../i18n';
import type { Held } from './attachments';

/**
 * 이 대화의 첨부 — 보낸 파일을 대화에서 빼는 유일한 곳이다.
 *
 * @param notice 한도에 걸려 열렸을 때의 거절 사유
 * @param onRemove 뺀 뒤, 또는 빼지 못한 것을 알린 뒤에 끝난다
 */
export function AttachmentsModal({ files, notice, onRemove, onClose }: {
  files: Held[]; notice: string; onRemove: (name: string) => Promise<void>; onClose: () => void;
}) {
  const [removing, setRemoving] = useState<ReadonlySet<string>>(new Set());

  async function remove(name: string) {
    setRemoving((r) => new Set(r).add(name));
    await onRemove(name);
    setRemoving((r) => new Set([...r].filter((n) => n !== name)));
  }

  return (
    // 처음 포커스는 닫기다 — 첫 줄의 빼기에 서면 Enter 한 번에 파일이 빠진다.
    <Modal open onClose={onClose} title={t('session.attachments.title')} message={notice} data-testid="attachments-modal"
      footer={<Button variant="secondary" autoFocus onClick={onClose}>{t('part.close')}</Button>}>
      <p>{t('session.attachments.hint')}</p>
      <AdminTable inertRows compact capped empty={files.length === 0 ? <AdminTableEmpty>{t('session.attachments.empty')}</AdminTableEmpty> : undefined}>
        <thead>
          <tr>
            <th>{t('session.attachments.name')}</th>
            <th className="admin-table__num">{t('session.attachments.size')}</th>
            <th aria-label={t('session.attachments.remove')} />
          </tr>
        </thead>
        <tbody>
          {files.map((f) => (
            <tr key={f.name}>
              <td className="cell-wrap">{f.name}</td>
              <td className="admin-table__num">{formatSize(f.size)}</td>
              <td className="admin-table__actions">
                <Button size="xs" variant="secondary" disabled={removing.has(f.name)} onClick={() => void remove(f.name)}
                  aria-label={t('session.attachments.removeNamed', { name: f.name })}>{t('session.attachments.remove')}</Button>
              </td>
            </tr>
          ))}
        </tbody>
      </AdminTable>
    </Modal>
  );
}
