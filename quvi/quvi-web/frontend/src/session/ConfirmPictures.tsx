import { useEffect, useRef, useState, type ClipboardEvent, type DragEvent } from 'react';
import { brandingImage } from '../branding';
import { Alert } from '../components/Alert';
import { Button } from '../components/Button';
import { nameOf, willOf } from '../components/ChangeTable';
import { cx } from '../components/cx';
import { FIRST_PICTURES } from '../components/Logo';
import { t } from '../i18n';
import { putCardPicture, readCardPicture } from './api';
import { describeFailure } from './failure';
import type { ConfirmationChange } from './types';

/** 칸 → 사람이 이 카드에 올린 그림. `value` 가 결정에 실리는 값이고, `url` 은 올린 그 파일이다. */
export type Picked = Readonly<Record<string, { value: string; url: string }>>;

export const stillWanted = (changes: readonly ConfirmationChange[], picked: Picked): boolean =>
  changes.some((ch) => ch.picture?.pick === 'wanted' && picked[ch.picture.field] === undefined);

const ACCEPT = '.png,.jpg,.jpeg,.webp,.svg,.ico,image/png,image/jpeg,image/webp,image/svg+xml,image/x-icon';

const LABELS: Readonly<Record<string, Parameters<typeof t>[0]>> = {
  logoLight: 'confirm.picture.logoLight', logoDark: 'confirm.picture.logoDark', mark: 'confirm.picture.mark', favicon: 'confirm.picture.favicon',
};

/** 이 그림이 놓일 바탕 — 로고는 제 바탕 하나, 나머지는 두 테마에 같이 쓰인다. */
const groundsOf = (field: string): ('light' | 'dark')[] =>
  (field === 'logoLight' ? ['light'] : field === 'logoDark' ? ['dark'] : ['light', 'dark']);

/** 로고 하나만 있으면 두 바탕에 그것이 쓰인다(Logo) — 비우는 로고의 자리에는 이 카드가 짝에 거는 새 그림이 선다. */
const PAIRS: Readonly<Record<string, string>> = { logoLight: 'logoDark', logoDark: 'logoLight' };

const keptOrFirst = (field: string, name: string | undefined) => (name === undefined ? FIRST_PICTURES[field] : brandingImage(name));

interface Props {
  sessionId: string;
  confirmationId: string;
  changes: readonly ConfirmationChange[];
  picked: Picked;
  disabled: boolean;
  onPicked: (field: string, next: Picked[string]) => void;
  onUploading: (on: boolean) => void;
}

/** 그림을 바꾸는 항목 — 지금 그림과 새 그림이 나란히 서고, 새 그림 자리에서 파일을 고르거나 끌어 놓거나 붙여 넣는다. */
export function ConfirmPictures({ changes, ...rest }: Props) {
  return (
    <div className="cv-confirm-pictures">
      {changes.map((ch) => (
        <PictureChange key={ch.picture!.field} change={ch} pair={changes.find((other) => other.picture!.field === PAIRS[ch.picture!.field])} {...rest} />
      ))}
      <p className="cv-confirm-meta">{t('confirm.picture.hint')}</p>
    </div>
  );
}

function PictureChange({ sessionId, confirmationId, change, pair, picked, disabled, onPicked, onUploading }:
  Omit<Props, 'changes'> & { change: ConfirmationChange; pair?: ConfirmationChange }) {
  const { field, now, then, pick } = change.picture!;
  const cleared = pick === undefined && then === undefined;
  const source = cleared && pair?.picture?.pick !== undefined ? pair.picture : change.picture!;
  const [given, setGiven] = useState<string | null | undefined>(undefined);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [over, setOver] = useState(false);
  const input = useRef<HTMLInputElement>(null);
  const urls = useRef<string[]>([]);
  const live = useRef(true);

  useEffect(() => {
    live.current = true;
    return () => {
      live.current = false;
      urls.current.forEach((url) => URL.revokeObjectURL(url));
      urls.current = [];
    };
  }, []);
  const urlOf = (blob: Blob) => {
    const url = URL.createObjectURL(blob);
    urls.current.push(url);
    return url;
  };
  useEffect(() => {
    if (source.pick !== 'given') return undefined;
    let current = true;
    readCardPicture(sessionId, confirmationId, source.field).then(
      (blob) => { if (current) setGiven(blob === null ? null : urlOf(blob)); },
      () => { if (current) setGiven(null); },
    );
    return () => { current = false; };
  }, [sessionId, confirmationId, source.field, source.pick]);

  const mine = picked[field];
  const shown = mine ?? (cleared && pair ? picked[pair.picture!.field] : undefined);
  const next = shown?.url ?? (source.pick === 'given' ? given : source.pick === 'wanted' ? undefined : keptOrFirst(field, then));
  const take = async (file: File | undefined) => {
    if (file === undefined || disabled || busy) return;
    setError('');
    setBusy(true);
    onUploading(true);
    try {
      const value = await putCardPicture(sessionId, confirmationId, field, file);
      if (live.current) onPicked(field, { value, url: urlOf(file) });
    } catch (e) {
      if (live.current) setError(describeFailure(e));
    } finally {
      if (live.current) setBusy(false);
      onUploading(false);
    }
  };
  const drag = (e: DragEvent) => {
    // 카드 밖의 입력창도 파일을 받는다 — 여기 놓은 것이 대화의 첨부가 되지 않게 한다.
    e.preventDefault();
    e.stopPropagation();
    setOver(e.type === 'dragenter' || e.type === 'dragover');
  };
  const label = field in LABELS ? t(LABELS[field]) : nameOf(change);
  return (
    <section className="cv-confirm-picture" aria-label={label} data-testid={`confirm-picture-${field}`}>
      <b className="cv-confirm-picture__name">{label}</b>
      <div className="cv-confirm-picture__pair">
        <figure>
          <figcaption>{t('confirm.changes.from')}</figcaption>
          <Grounds field={field} src={keptOrFirst(field, now)} alt={`${label} · ${t('confirm.changes.from')}`} broken={t('confirm.picture.unread')} />
        </figure>
        <figure className={cx('cv-confirm-picture__new', over && 'is-over')} tabIndex={0} aria-busy={busy} data-takes-files data-testid={`confirm-picture-new-${field}`}
          onDragEnter={drag} onDragOver={drag} onDragLeave={drag}
          onDrop={(e) => { drag(e); void take(e.dataTransfer.files[0]); }}
          onPaste={(e: ClipboardEvent) => {
            if (e.clipboardData.files.length === 0) return;
            e.preventDefault();
            e.stopPropagation();
            void take(e.clipboardData.files[0]);
          }}>
          <figcaption>{t('confirm.changes.to')}</figcaption>
          {next ? <Grounds key={next} field={field} src={next} alt={`${label} · ${t('confirm.changes.to')}`} broken={t('confirm.picture.undrawn')} />
            : <p className="cv-confirm-picture__none">{next === null ? `${t('confirm.picture.unread')} · ${willOf(source === pair?.picture ? pair : change)}` : source.pick === 'wanted' ? t('confirm.picture.none') : ''}</p>}
          <Button variant="secondary" size="sm" busy={busy} disabled={disabled || busy} data-testid={`confirm-picture-choose-${field}`}
            onClick={() => input.current?.click()}>
            {t(pick === 'wanted' && mine === undefined ? 'confirm.picture.choose' : 'confirm.picture.replace')}
          </Button>
          <input ref={input} type="file" hidden accept={ACCEPT} data-testid={`confirm-picture-file-${field}`}
            onChange={(e) => {
              const file = e.target.files?.[0];
              // 같은 파일을 고쳐 다시 골라도 알아채게 한다.
              e.target.value = '';
              void take(file);
            }} />
        </figure>
      </div>
      {error && <Alert tone="error" compact>{error}</Alert>}
    </section>
  );
}

/** ⛔ 그림은 `<img>` 로만 그린다 — SVG 는 문서로 열리면 스크립트가 돈다. */
function Grounds({ field, src, alt, broken }: { field: string; src: string; alt: string; broken: string }) {
  const [failed, setFailed] = useState(false);
  if (failed) return <p className="cv-confirm-picture__none">{broken}</p>;
  return (
    <div className="cv-confirm-picture__grounds">
      {groundsOf(field).map((ground, i) => (
        <span key={ground} className="cv-confirm-picture__ground" data-theme-preview={ground}>
          <img src={src} alt={i === 0 ? alt : ''} onError={() => setFailed(true)} />
        </span>
      ))}
    </div>
  );
}
