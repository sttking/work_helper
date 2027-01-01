// web_quvi templates/chat/fragments/modals/inquiry-purpose-modal.html 과 chat-panel.html 머리 줄의 #inquiryPurposeChip 을 React 로
// 옮긴 것. 판단은 inquiry-purpose.ts 가 하고, 여기는 그 상태를 그린다.
//
// 처음 고를 때는 닫을 수 없다 — 닫기가 없고 Esc·배경은 아무 일도 하지 않으며, 고르지 않고 나가는 길은 로그아웃 하나다. 고르기 전의
// 질문은 quvi 가 거절하므로, 닫을 수 있게 두면 빈손으로 질문을 보내 거절만 받는다. 끌어 옮기지도 못한다 — 옮긴 창은 막을 걷어 고르기
// 전에 뒤 화면이 눌린다. 조회마다 고르는 창은 닫을 수 있고 닫으면 그 보내기만 접힌다.
import './inquiry-purpose.css';
import { t } from '../../i18n';
import { Button } from '../../components/Button';
import { ChoiceList } from '../../components/ChoiceList';
import { FormGroup } from '../../components/FormGroup';
import { InfoTip } from '../../components/InfoTip';
import { Modal } from '../../components/Modal';
import { tn } from '../data/breakdown';
import { InquiryPurpose } from './inquiry-purpose';
import { useWorkspaceVersion } from './store';

/** 이번 접속에 고른 조회 목적 — 질문마다 함께 기록되므로 무엇으로 묻고 있는지 늘 보인다. [변경] 은 운영자가 허용했을 때만 선다. */
export function InquiryPurposeChip() {
  useWorkspaceVersion();
  const chip = InquiryPurpose.chip();
  if (!chip) return null;
  return (
    <div className="inquiry-purpose-chip" id="inquiryPurposeChip" data-testid="inquiry-purpose-chip">
      <span className="inquiry-purpose-chip__label" id="inquiryPurposeChipLabel" data-tooltip={chip.reason || undefined}
        data-tooltip-pos="bottom">
        <span className="inquiry-purpose-chip__text">{tn('chat_my.inquiryPurpose.chip', chip.name)}</span>
      </span>
      {chip.change && (
        <Button variant="ghost" size="xs" className="inquiry-purpose-chip__change" id="inquiryPurposeChange"
          data-testid="inquiry-purpose-change" onClick={() => InquiryPurpose.openPicker()}>
          {t('chat_my.inquiryPurpose.change')}
        </Button>
      )}
    </div>
  );
}

export function InquiryPurposeDialog() {
  useWorkspaceVersion();
  const p = InquiryPurpose;
  if (!p.open) return null;
  const options = p.options();
  const need = p.reasonNeed();
  return (
    <Modal open pinned closable={!p.mandatory} onClose={() => void p.dismiss()} className="inquiry-purpose-modal"
      data-testid="inquiry-purpose-modal" message={p.error ?? ''}
      title={<>{t('chat_my.inquiryPurpose.title')}<InfoTip text={t(p.each ? 'chat_my.inquiryPurpose.hint.each' : 'chat_my.inquiryPurpose.hint')} /></>}
      footerLeft={p.each ? (
        <Button variant="dark" size="sm" id="inquiryPurposeCancel" data-testid="inquiry-purpose-cancel" onClick={() => void p.dismiss()}>
          {t('chat_my.inquiryPurpose.cancel')}
        </Button>
      ) : (
        // 로그아웃은 고르지 않고 나가는 유일한 길이라 확정과 떨어뜨려 왼쪽 끝에 둔다.
        <Button variant="dark" size="sm" id="inquiryPurposeLogout" data-testid="inquiry-purpose-logout" onClick={() => p.signOut()}>
          {t('auth.signOut')}
        </Button>
      )}
      footer={(
        <Button variant="primary" size="sm" id="inquiryPurposeConfirm" data-testid="inquiry-purpose-confirm" busy={p.saving}
          disabled={options.length === 0} onClick={() => void p.submit()}>
          {t('chat_my.inquiryPurpose.confirm')}
        </Button>
      )}>
      {p.each && (
        <p className="inquiry-purpose__for" id="inquiryPurposeFor" data-testid="inquiry-purpose-for">
          {t(p.kind === 'output' ? 'chat_my.inquiryPurpose.forOutput'
            : p.kind === 'sql' ? 'chat_my.inquiryPurpose.forSql'
            : p.kind === 'page' ? 'chat_my.inquiryPurpose.forPage' : 'chat_my.inquiryPurpose.forQuestion')}
        </p>
      )}
      <FormGroup label={t('chat_my.inquiryPurpose.purpose')}>
        {options.length > 0 ? (
          <ChoiceList aria-label={t('chat_my.inquiryPurpose.purpose')} name="inquiryPurpose" value={p.picked}
            onChange={(code) => p.pick(code)}
            options={options.map((o) => ({ value: o.code, title: o.name, testId: `inquiry-purpose-${o.code}` }))} />
        ) : (
          <p className="inquiry-purpose__empty">{t('chat_my.inquiryPurpose.noOptions')}</p>
        )}
      </FormGroup>
      {/* 고른 목적의 이용 사유 요구(필수·선택·없음)에 따라 서거나 감춰진다. */}
      {need !== 'NONE' && (
        <FormGroup htmlFor="inquiryPurposeReason" required={need === 'REQUIRED'}
          label={need === 'REQUIRED' ? t('chat_my.inquiryPurpose.reason') : (
            <>{t('chat_my.inquiryPurpose.reason')}<span className="inquiry-purpose__optional">{t('chat_my.inquiryPurpose.optional')}</span></>
          )}>
          <textarea id="inquiryPurposeReason" data-testid="inquiry-purpose-reason" rows={3} maxLength={500}
            required={need === 'REQUIRED'} placeholder={t('chat_my.inquiryPurpose.reasonPlaceholder')} value={p.reason}
            onChange={(e) => p.setReason(e.target.value)} />
        </FormGroup>
      )}
    </Modal>
  );
}
