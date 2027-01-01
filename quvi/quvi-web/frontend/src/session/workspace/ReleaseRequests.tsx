// web_quvi templates/chat/fragments/modals/release-request-modal.html 의 요청 창과 workspace.html 의 #dbViewRelease 를 React 로 옮긴
// 것. 판단은 release-request.ts 가 하고, 여기는 그 상태를 그린다. 낸 요청의 목록·상세와 결정은 설정 ▸ 내 것의 창이다 — 줄의 [상세] 는
// 그 창을 그 요청의 상세로 연다.
import './release-request.css';
import { t } from '../../i18n';
import { Button } from '../../components/Button';
import { FormGroup } from '../../components/FormGroup';
import { InfoTip } from '../../components/InfoTip';
import { LinkButton } from '../../components/LinkButton';
import { Modal } from '../../components/Modal';
import { ReleaseModal } from '../../settings/MineRelease';
import { MAX_DAYS, ReleaseRequests, ResultRelease } from './release-request';
import { useWorkspaceVersion } from './store';

/** 결과 표 옆의 해제 요청 줄 — 권한 고지 줄 바로 아래, 같은 시작선·바탕이고 끝에 단추가 선다. */
export function ResultReleaseLine() {
  useWorkspaceVersion();
  const line = ResultRelease.line;
  const ref = ResultRelease.current;
  return (
    <div className="db-view-release" id="dbViewRelease" data-testid="db-view-release" hidden={!line}>
      {line?.text && <span className="db-view-release__text" data-testid="db-view-release-text">{line.text}</span>}
      {line?.requestId != null && (
        <LinkButton className="db-view-release__link" data-act="details" onClick={() => ReleaseRequests.openMine(line.requestId!)}>
          {t('chat_my.releaseRequest.line.details')}
        </LinkButton>
      )}
      {line?.action && ref && (
        <Button variant="dark" size="sm" data-act="request" data-testid="db-view-release-request"
          title={t('chat_my.releaseRequest.line.requestTitle')} onClick={() => ReleaseRequests.openRequestFlow(ref)}>
          {t(line.action === 'again' ? 'chat_my.releaseRequest.line.again' : 'chat_my.releaseRequest.line.request')}
        </Button>
      )}
    </div>
  );
}

/** 요청 창과, [상세] 로 연 내 해제 요청. */
export function ReleaseRequestDialogs() {
  useWorkspaceVersion();
  const detailId = ReleaseRequests.detailId;
  return (
    <>
      <RequestFlowDialog />
      {detailId !== null && <ReleaseModal openFirst={detailId} onClose={() => ReleaseRequests.closeMine()} />}
    </>
  );
}

/** 요청 창 — 무엇이 풀리고 무엇이 풀리지 않는지는 요청하기 전에 읽어야 하는 말이라 접지 않고 늘 보인다. */
function RequestFlowDialog() {
  const flow = ReleaseRequests.flow;
  if (!flow) return null;
  return (
    <Modal open onClose={() => void ReleaseRequests.closeFlow()} title={t('chat_page.releaseRequest.flow.title')}
      className="release-request-flow" data-testid="release-request-flow" message={flow.error ?? ''}
      footer={(
        <>
          <Button variant="dark" size="sm" id="releaseRequestCancel" disabled={flow.sending}
            onClick={() => void ReleaseRequests.closeFlow()}>
            {t('part.cancel')}
          </Button>
          <Button variant="primary" size="sm" id="releaseRequestSubmit" data-testid="release-request-submit" busy={flow.sending}
            onClick={() => void ReleaseRequests.submitFlow()}>
            {t('chat_page.releaseRequest.flow.submit')}
          </Button>
        </>
      )}>
      <ul className="release-coverage">
        <li>{t('chat_page.releaseRequest.flow.covers')}</li>
        <li>{t('chat_page.releaseRequest.flow.notCovers')}</li>
        <li>{t('chat_page.releaseRequest.flow.everyone')}</li>
      </ul>
      <FormGroup label={t('chat_page.releaseRequest.flow.reason')} htmlFor="releaseRequestReason">
        <textarea id="releaseRequestReason" data-testid="release-request-reason" rows={4} value={flow.reason} autoFocus
          placeholder={t('chat_page.releaseRequest.flow.reason.placeholder')} disabled={flow.sending}
          onChange={(e) => ReleaseRequests.setFlow({ reason: e.target.value })} />
      </FormGroup>
      <FormGroup label={t('chat_page.releaseRequest.flow.days')} htmlFor="releaseRequestDays"
        labelExtra={<InfoTip text={t('chat_page.releaseRequest.flow.days.hint')} />}>
        <input type="number" id="releaseRequestDays" data-testid="release-request-days" min={1} max={MAX_DAYS} step={1} value={flow.days}
          disabled={flow.sending} onChange={(e) => ReleaseRequests.setFlow({ days: e.target.value })} />
      </FormGroup>
    </Modal>
  );
}
