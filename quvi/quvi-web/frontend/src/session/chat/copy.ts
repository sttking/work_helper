import { useEffect, useRef, useState } from 'react';
import { t } from '../../i18n';
import { showAlert } from '../../components/Toast';
import { plainTags } from './personTags';

// Without HTTPS there is no navigator.clipboard — fall back to execCommand, whose false is a failure, not a copy.
export function copyText(raw: string): Promise<void> {
  const text = plainTags(raw);
  if (navigator.clipboard?.writeText) return navigator.clipboard.writeText(text);
  const area = document.createElement('textarea');
  area.value = text;
  area.style.position = 'fixed';
  area.style.opacity = '0';
  document.body.appendChild(area);
  area.select();
  let ok = false;
  try {
    ok = document.execCommand?.('copy') ?? false;
  } catch {
    // A browser that refuses the command throws instead of answering false — the same failure.
  } finally {
    area.remove();
  }
  return ok ? Promise.resolve() : Promise.reject(new Error('execCommand copy failed'));
}

/** web_quvi bindCopyButton — copies, then shows the check for 1.5s; a failure says to select the text by hand. */
export function useCopy(): [boolean, (text: string) => void] {
  const [copied, setCopied] = useState(false);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);
  useEffect(() => () => { if (timer.current) clearTimeout(timer.current); }, []);
  const copy = (text: string) => {
    copyText(text).then(() => {
      if (timer.current) clearTimeout(timer.current);
      setCopied(true);
      timer.current = setTimeout(() => setCopied(false), 1500);
    }, () => showAlert(t('chat.copyFailed'), 'error'));
  };
  return [copied, copy];
}
