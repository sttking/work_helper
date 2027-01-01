import { useEffect, useRef, useState } from 'react';
import { Alert } from '../components/Alert';
import { Button } from '../components/Button';
import { copyText } from '../components/CodeCopy';
import { showAlert } from '../components/Toast';
import { t, type StringKey } from '../i18n';
import type { IssuedValue } from './api';

interface Words {
  name: StringKey;
  guide: StringKey;
}

// The names the agent's writes give their values (`ConfirmCard.issues`).
const WORDS: Record<string, Words> = {
  password: { name: 'confirm.issued.password', guide: 'confirm.issued.password.guide' },
  code: { name: 'confirm.issued.signupCode', guide: 'confirm.issued.signupCode.guide' },
  token: { name: 'confirm.issued.scimToken', guide: 'confirm.issued.scimToken.guide' },
  'call key': { name: 'confirm.issued.callKey', guide: 'confirm.issued.callKey.guide' },
};

const DONE_MS = 1500;

function CopyButton({ value }: { value: string }) {
  const [done, setDone] = useState(false);
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);
  useEffect(() => () => clearTimeout(timer.current), []);
  const copy = () => void copyText(value).then(() => {
    setDone(true);
    clearTimeout(timer.current);
    timer.current = setTimeout(() => setDone(false), DONE_MS);
  }, () => showAlert(t('part.copyFailed'), 'error'));
  return (
    <Button variant="primary" size="sm" onClick={copy} data-testid="confirm-issued-copy">
      {t(done ? 'confirm.issued.copied' : 'part.copy')}
    </Button>
  );
}

/** What the approved write made, shown this once: what it is, whom it goes to and what to do when it is lost. */
export function IssuedValues({ id, values, onTaken }: { id: string; values: IssuedValue[]; onTaken?: () => void }) {
  return (
    <Alert tone="warning" data-find="off" data-testid={`confirm-issued-${id}`}>
      <div className="cv-confirm-issued">
        {values.map((v) => {
          const words = WORDS[v.name];
          return (
            <div key={v.name} className="cv-confirm-issued">
              <div className="cv-confirm-issued-row">
                <b>{words ? t(words.name) : v.name}</b>
                <code className="cv-confirm-issued-value">{v.value}</code>
                <CopyButton value={v.value} />
              </div>
              <div>{t(words?.guide ?? 'confirm.issued.other.guide')}</div>
            </div>
          );
        })}
        <div><Button variant="secondary" size="sm" onClick={onTaken}>{t('confirm.issued.done')}</Button></div>
      </div>
    </Alert>
  );
}
