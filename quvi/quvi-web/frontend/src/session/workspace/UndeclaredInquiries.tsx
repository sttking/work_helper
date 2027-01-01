// web_quvi templates/chat/fragments/modals/undeclared-inquiries-modal.html 과 chat-panel.html 머리 줄의 #undeclaredInquiriesBtn 을
// React 로 옮긴 것. 판단은 undeclared-inquiries.ts 가 하고, 여기는 그 상태를 web_quvi 와 같은 class 로 그린다.
import './inquiry-purpose.css';
import './undeclared-inquiries.css';
import { t } from '../../i18n';
import { Button } from '../../components/Button';
import { ChoiceList } from '../../components/ChoiceList';
import { FormGroup } from '../../components/FormGroup';
import { InfoTip } from '../../components/InfoTip';
import { Loading } from '../../components/Loading';
import { Modal } from '../../components/Modal';
import { tn } from '../data/breakdown';
import { timeOf } from './release-request';
import { useWorkspaceVersion } from './store';
import { UndeclaredInquiries, badgeText, type UndeclaredItem } from './undeclared-inquiries';

const KIND = {
  QUESTION: 'chat_my.inquiryPurpose.undeclared.kind.QUESTION',
  EXECUTE_SQL: 'chat_my.inquiryPurpose.undeclared.kind.EXECUTE_SQL',
  DOWNLOAD: 'chat_my.inquiryPurpose.undeclared.kind.DOWNLOAD',
} as const;

function kindLabel(kind: string): string {
  const key = KIND[kind as keyof typeof KIND];
  return key ? t(key) : String(kind || '');
}

// 질문은 글, SQL 실행은 문장, 내려받기는 파일 형식이 그 조회를 가린다.
function summaryOf(item: UndeclaredItem): string {
  if (item.preview) return item.preview;
  return item.fileFormat ? String(item.fileFormat).toUpperCase() : '';
}

/**
 * 머리 줄의 「선언 안 된 조회」 — 조회한 뒤에 목적을 선언하는 Universe 에서만 선다. 아직 선언하지 않은 조회가 있으면 건수가 붙고,
 * 눌러도 질문은 막히지 않는다.
 */
export function UndeclaredInquiriesButton() {
  useWorkspaceVersion();
  if (!UndeclaredInquiries.active) return null;
  const count = badgeText(UndeclaredInquiries.total);
  return (
    <button type="button" className="undeclared-inquiries-btn" id="undeclaredInquiriesBtn" data-testid="undeclared-inquiries-btn"
      onClick={() => void UndeclaredInquiries.openModal()}>
      <span>{t('chat_my.inquiryPurpose.undeclared.entry')}</span>
      {count && <span className="undeclared-inquiries-btn__count" id="undeclaredInquiriesCount" data-testid="undeclared-count">{count}</span>}
    </button>
  );
}

/** 고른 조회들에 목적(과 이용 사유) 하나를 한 번에 선언하는 창. 목록은 창 안에서 스크롤하고 목적 고르기 칸은 늘 아래에 선다. */
export function UndeclaredInquiriesDialog() {
  useWorkspaceVersion();
  const u = UndeclaredInquiries;
  if (!u.open) return null;
  const need = u.reasonNeed();
  return (
    <Modal open onClose={() => u.close()} size="lg" className="undeclared-modal" message={u.error ?? ''}
      title={<>{t('chat_my.inquiryPurpose.undeclared.title')}<InfoTip text={t('chat_my.inquiryPurpose.undeclared.hint')} /></>}
      footer={(
        <Button variant="primary" size="sm" id="undeclaredDeclare" data-testid="undeclared-declare" busy={u.declaring}
          disabled={u.options.length === 0} onClick={() => void u.declare()}>
          {t('chat_my.inquiryPurpose.undeclared.declare')}
        </Button>
      )}>
      <div className="undeclared__toolbar">
        <label className="undeclared__all">
          <input type="checkbox" id="undeclaredAll" data-testid="undeclared-all" checked={u.allSelected()}
            onChange={(e) => u.selectAll(e.target.checked)} />
          <span>{t('chat_my.inquiryPurpose.undeclared.selectAll')}</span>
        </label>
        <span className="undeclared__count" id="undeclaredCount">{tn('chat_my.inquiryPurpose.undeclared.selected', u.selected.size)}</span>
      </div>
      <div className="undeclared__list" id="undeclaredList" data-testid="undeclared-list">
        {u.listFailed ? (
          <p className="undeclared__empty">{t('chat_my.inquiryPurpose.undeclared.loadFailed')}</p>
        ) : u.loading && u.items.length === 0 ? (
          <Loading />
        ) : u.items.length === 0 ? (
          <p className="undeclared__empty">{t('chat_my.inquiryPurpose.undeclared.empty')}</p>
        ) : u.items.map((item) => (
          <label key={item.key} className="undeclared-item">
            <input type="checkbox" data-key={item.key} checked={u.selected.has(item.key)}
              onChange={(e) => u.toggle(item.key, e.target.checked)} />
            <span className="undeclared-item__kind">{kindLabel(item.kind)}</span>
            <span className="undeclared-item__time">{timeOf(item.occurredAt)}</span>
            <span className="undeclared-item__preview" title={summaryOf(item)}>{summaryOf(item)}</span>
          </label>
        ))}
      </div>
      {u.hasMore() && (
        <div className="undeclared__more" id="undeclaredMoreRow">
          <Button variant="dark" size="sm" id="undeclaredMore" data-testid="undeclared-more" busy={u.loading}
            onClick={() => void u.more()}>
            {t('part.showMore')}
          </Button>
        </div>
      )}
      <div className="undeclared__form">
        <FormGroup label={<span id="undeclaredOptionsLabel">{t('chat_my.inquiryPurpose.purpose')}</span>}>
          {u.options.length > 0 ? (
            <ChoiceList aria-label={t('chat_my.inquiryPurpose.purpose')} name="undeclaredPurpose" value={u.picked}
              onChange={(code) => u.pick(code)}
              options={u.options.map((o) => ({ value: o.code, title: o.name, testId: `undeclared-purpose-${o.code}` }))} />
          ) : (
            <p className="inquiry-purpose__empty">{t('chat_my.inquiryPurpose.noOptions')}</p>
          )}
        </FormGroup>
        {need !== 'NONE' && (
          <FormGroup htmlFor="undeclaredReason" required={need === 'REQUIRED'}
            label={need === 'REQUIRED' ? t('chat_my.inquiryPurpose.reason') : (
              <>{t('chat_my.inquiryPurpose.reason')}<span className="inquiry-purpose__optional">{t('chat_my.inquiryPurpose.optional')}</span></>
            )}>
            <textarea id="undeclaredReason" data-testid="undeclared-reason" rows={2} maxLength={500} required={need === 'REQUIRED'}
              placeholder={t('chat_my.inquiryPurpose.reasonPlaceholder')} value={u.reason}
              onChange={(e) => u.setReason(e.target.value)} />
          </FormGroup>
        )}
      </div>
    </Modal>
  );
}
