import type { ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from '../components/cx';
import { extLabel, formatSize } from '../components/AttachmentChip';
import { Icon } from '../components/Icon';

export const fileTitle = (name: string): string => name.split('/').pop() ?? name;

interface Props {
  name: string;
  size?: number;
  /** 이름 아래 줄 — 없으면 확장자와 크기. */
  sub?: ReactNode;
  /** 오른쪽 판이 지금 이 파일을 보이고 있다. */
  open?: boolean;
  onOpen: () => void;
  /** 오른쪽 끝 내려받기 단추 — 누르면 판을 열지 않고 바로 내려받는다. */
  onDownload?: () => void;
  testId?: string;
  /** Told of the card, for whoever saves the file on the person's words (screen/downloads.ts). */
  at?: (el: Element | null) => void;
}

/** 결과 파일 하나 — 카드를 누르면 오른쪽 판에서 열리고, 오른쪽 내려받기 단추를 누르면 바로 내려받는다. */
export function ResultFile({ name, size, sub, open = false, onOpen, onDownload, testId, at }: Props) {
  const title = fileTitle(name);
  const downloadLabel = t('session.file.download', { name: title });
  return (
    <div ref={at} data-find-kind="file" data-looks="keeps"
      className={cx('result-box result-box--file', open && 'is-open', onDownload && 'has-download')}
      aria-pressed={open} data-testid={testId} onClick={onOpen}>
      <button type="button" className="result-box__main" title={t('canvas.box.open')} aria-pressed={open}>
        <span className="result-box__icon" aria-hidden><Icon name="fileText" /></span>
        <span className="result-box__text">
          <span className="result-box__title" title={name}>{title}</span>
          <span className="result-box__meta">{sub ?? [extLabel(title), formatSize(size)].filter(Boolean).join(' · ')}</span>
        </span>
        {!onDownload && <Icon name="openPane" className="result-box__go" />}
      </button>
      {onDownload && (
        <button type="button" className="result-box__download" title={downloadLabel} aria-label={downloadLabel}
          data-testid={testId ? `${testId}-download` : undefined}
          onClick={(e) => { e.stopPropagation(); onDownload(); }}>
          <Icon name="download" />
        </button>
      )}
    </div>
  );
}
