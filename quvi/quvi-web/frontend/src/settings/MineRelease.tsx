import { useEffect, useState } from 'react';
import { Clip } from '../components/AdminTable';
import { Alert } from '../components/Alert';
import { DataGrid, DataGridCell, DataGridRow } from '../components/DataGrid';
import { DetailPanel, DetailText } from '../components/DetailPanel';
import { EmptyState } from '../components/EmptyState';
import { Modal } from '../components/Modal';
import { StatusBadge, type StatusTone } from '../components/StatusBadge';
import { t, type StringKey } from '../i18n';
import { getReleaseRequest, listReleaseRequests, type ReleaseRequest } from './mineApi';
import { BackButton, MoreButton, Slot, rowPress, sentenceOf, usePaged, useWhen } from './mineShared';
import './mine.css';

const STATE_LABEL: Record<string, StringKey> = {
  PENDING: 'settings.mine.release.status.pending',
  APPROVED: 'settings.mine.release.status.approved',
  REJECTED: 'settings.mine.release.status.rejected',
  CANCELED: 'settings.mine.release.status.canceled',
  REVOKED: 'settings.mine.release.status.revoked',
  EXPIRED: 'settings.mine.release.status.expired',
};
const STATE_TONE: Record<string, StatusTone> = { APPROVED: 'success', REJECTED: 'error', REVOKED: 'error' };

/** What the screen draws — the stored state with expiry added on (the data server works it out). */
function stateOf(v: ReleaseRequest): string {
  return v.displayState || v.state || 'PENDING';
}

function StateChip({ state }: { state: string }) {
  const key = STATE_LABEL[state];
  return <StatusBadge tone={STATE_TONE[state] ?? 'neutral'} data-state={state}>{key ? t(key) : state}</StatusBadge>;
}

/**
 * My release requests (what I asked for), read only, opened from a request's line in the conversation. Withdrawing one is asked
 * of the agent in chat, which calls quvi's own tool; the detail says so where web_quvi had the button. Deciding is asked there too.
 *
 * @param openFirst the request to stand on first — the result line's [Details]
 */
export function ReleaseModal({ openFirst, onClose }: { openFirst?: number; onClose: () => void }) {
  const [openId, setOpenId] = useState<number | null>(openFirst ?? null);
  const list = usePaged((page) => listReleaseRequests(page));
  const when = useWhen();

  return (
    <Modal open onClose={onClose} title={t('settings.mine.release.title')} size="lg"
      data-testid="mine-release">
      {openId !== null
        ? <ReleaseDetail id={openId} onBack={() => setOpenId(null)} />
        : (
          <Slot error={list.error} ready={list.rows !== null}>
            {list.rows !== null && list.rows.length === 0 && (
              <EmptyState data-testid="mine-release-empty">
                <strong>{t('settings.mine.release.empty')}</strong>
                <p>{t('settings.mine.release.emptyHint')}</p>
              </EmptyState>
            )}
            {list.rows !== null && list.rows.length > 0 && (
              <>
                <DataGrid columns="minmax(0, 1fr) auto" data-testid="mine-release-list">
                  {list.rows.map((v) => {
                    const asked = when(v.createdAt);
                    const meta = [asked && t('settings.mine.release.createdAt', { when: asked }),
                      t('settings.mine.release.daysAsked', { n: v.requestedDays ?? '' })].filter(Boolean).join(' · ');
                    return (
                      <DataGridRow key={v.id} data-testid={`mine-release-${v.id}`} {...rowPress(() => setOpenId(v.id))}>
                        <DataGridCell className="st-line">
                          <Clip text={v.reason || t('settings.mine.release.noReason')} />
                          <span className="st-line__desc">{meta}</span>
                        </DataGridCell>
                        <DataGridCell align="middle"><StateChip state={stateOf(v)} /></DataGridCell>
                      </DataGridRow>
                    );
                  })}
                </DataGrid>
                <MoreButton shown={list.rows.length} total={list.total} busy={list.busy} onMore={list.more} />
              </>
            )}
          </Slot>
        )}
    </Modal>
  );
}

function ReleaseDetail({ id, onBack }: { id: number; onBack: () => void }) {
  const [view, setView] = useState<ReleaseRequest | null>(null);
  const [error, setError] = useState<string | null>(null);
  const when = useWhen();

  useEffect(() => {
    let live = true;
    getReleaseRequest(id).then((v) => { if (live) setView(v); }, (e: unknown) => { if (live) setError(sentenceOf(e)); });
    return () => { live = false; };
  }, [id]);

  return (
    <div className="st-detail" data-testid="mine-release-detail">
      <BackButton label={t('settings.mine.release.back')} onClick={onBack} />
      <Slot error={error} ready={view !== null}>
        {view !== null && (
          <>
            <div className="st-detail__meta">
              <StateChip state={stateOf(view)} />
              <span>{t('settings.mine.release.createdAt', { when: when(view.createdAt) })}</span>
            </div>
            <DetailPanel title={t('settings.mine.release.reason')}>
              <DetailText>{view.reason || t('settings.mine.release.noReason')}</DetailText>
            </DetailPanel>
            <DetailPanel title={t('settings.mine.release.terms')}>
              <DetailText>{terms(view, when)}</DetailText>
            </DetailPanel>
            {view.decisionNote && (
              <DetailPanel title={t('settings.mine.release.decisionNote')}>
                <DetailText>{view.decisionNote}</DetailText>
              </DetailPanel>
            )}
            {stateOf(view) === 'PENDING' && (
              <Alert tone="info" compact data-testid="mine-release-by-chat">
                {t('settings.mine.release.byChat')}
              </Alert>
            )}
          </>
        )}
      </Slot>
    </div>
  );
}

/** The days asked and — once decided — who decided and when the Permit ends. */
function terms(v: ReleaseRequest, when: (v: ReleaseRequest['permitUntil']) => string): string {
  const parts = [t('settings.mine.release.daysAsked', { n: v.requestedDays ?? '' })];
  const state = stateOf(v);
  if (v.decidedBy && state !== 'PENDING') parts.push(t('settings.mine.release.decidedBy', { name: v.decidedBy }));
  if (v.permitUntil && (v.state === 'APPROVED' || v.state === 'REVOKED')) {
    parts.push(t(state === 'APPROVED' ? 'settings.mine.release.permitUntil' : 'settings.mine.release.permitWas', { when: when(v.permitUntil) }));
  }
  return parts.join(' · ');
}
