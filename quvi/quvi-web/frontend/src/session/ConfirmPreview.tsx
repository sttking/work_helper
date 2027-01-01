import { useEffect, useRef, useState } from 'react';
import { AttachedFrame } from '../host/AttachedFrame';
import { handToolScreen, readToolScreen, resultText, type AttachedScreen } from '../host/toolScreen';
import { Button } from '../components/Button';
import { Loading } from '../components/Loading';
import { t } from '../i18n';
import type { ConfirmationEntry } from './types';

/**
 * 확인 카드에 서는 화면 — 아직 붙지 않은 Tool Screen 을 미리 볼 결과로 그리거나, 서버가 물음과 함께 낸 화면을 그린다. 그리지 못해도
 * 카드는 누를 수 있고, 붙은 화면이 아니라 실패를 알리지 않는다.
 */
export function ConfirmPreview({ at, wide, onWide, onFailed }: {
  at: NonNullable<ConfirmationEntry['preview']>;
  /** 카드가 창 전체로 넓혀져 있다. */
  wide: boolean;
  onWide: (wide: boolean) => void;
  /** 화면을 받지 못했거나 그리지 못했다. */
  onFailed: () => void;
}) {
  const [screen, setScreen] = useState<AttachedScreen | null | undefined>(undefined);
  const [failed, setFailed] = useState(false);

  const failedRef = useRef(onFailed);
  failedRef.current = onFailed;
  const missing = screen === null || failed;
  useEffect(() => {
    if (missing) failedRef.current();
  }, [missing]);

  useEffect(() => {
    let live = true;
    readToolScreen(at.sessionId, at.workflowId, at.callId, false).then(
      (read) => { if (live) setScreen(read); },
      () => { if (live) setScreen(null); },
    );
    return () => { live = false; };
  }, [at.sessionId, at.workflowId, at.callId]);

  // 물음과 함께 온 화면에는 결과가 없다 — 그리지 못하면 보여 줄 글도 없다.
  const result = screen ? resultText(screen) : '';
  return (
    <section className="cv-confirm-preview" aria-label={t('toolScreen.preview')} data-testid="confirm-preview">
      <div className="cv-confirm-preview-head">
        <span className="cv-confirm-meta">{t('toolScreen.preview')}</span>
        {screen && !failed && (
          <Button variant="secondary" size="sm" data-looks="keeps" aria-expanded={wide} data-testid="confirm-preview-wide" onClick={() => onWide(!wide)}>
            {t(wide ? 'toolScreen.previewNarrow' : 'toolScreen.previewWide')}
          </Button>
        )}
      </div>
      {screen === undefined && <Loading />}
      {screen === null && <p className="tool-screen-failed" role="alert">{t('toolScreen.previewUnread')}</p>}
      {screen && failed && (
        <div className="tool-screen-failed">
          <p role="alert">{t(result === '' ? 'toolScreen.previewUnread' : 'toolScreen.failed')}</p>
          {result !== '' && (
            <details>
              <summary>{t('toolScreen.showResult')}</summary>
              <pre className="tool-screen-result">{result}</pre>
            </details>
          )}
        </div>
      )}
      {screen && !failed && (
        <div className="cv-confirm-preview-frame">
          <AttachedFrame screen={screen} title={screen.tool} className="tool-call-frame"
            hand={(page) => handToolScreen(at.sessionId, at.workflowId, at.callId, page)} onFailed={() => setFailed(true)} />
        </div>
      )}
    </section>
  );
}
