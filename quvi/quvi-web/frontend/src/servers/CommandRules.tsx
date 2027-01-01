import { useState } from 'react';
import { Alert } from '../components/Alert';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { CodePreview } from '../components/CodePreview';
import { cx } from '../components/cx';
import { Icon } from '../components/Icon';
import { InfoTip, InfoTipHead } from '../components/InfoTip';
import { showAlert } from '../components/Toast';
import { t, type StringKey } from '../i18n';
import { addDomainPattern, removeDomainPattern, ServersRefused } from './api';

// q-play's 명령 규칙 on a customer domain's sheet and its "항상 승인받기" list (web/src/servers/AgentSettings.tsx): the one rule
// set, explained, and the plain-text patterns a manager adds for one server (RD-I4). A manager edits; anyone else reads.
// ⚠ Hiding a control is not refusing — the server asks the Permission on every write, and a pattern only adds asks.

/** The longest pattern the server keeps. */
export const PATTERN_MAX = 200;

const REFUSED: Record<string, StringKey> = {
  empty: 'servers.rules.refused.empty',
  'too-long': 'servers.rules.refused.tooLong',
  duplicate: 'servers.rules.refused.duplicate',
  'not-found': 'servers.rules.refused.notFound',
  forbidden: 'servers.refused.forbidden',
};

/** A refusal in the person's words, or the generic one. */
export function patternRefusal(e: unknown): string {
  if (e instanceof ServersRefused) return t(REFUSED[e.reason] ?? 'servers.notSaved');
  return t('servers.notSaved');
}

/** A list of plain-text patterns, with a remove on each and an add line for whoever may edit. `compact` sits in a table cell. */
export function PatternList({ patterns, canEdit, label, onAdd, onRemove, compact = false }: {
  patterns: string[];
  canEdit: boolean;
  /** The add field's accessible name. */
  label: string;
  /** Rejects with the server's refusal. */
  onAdd: (pattern: string) => Promise<void>;
  onRemove: (pattern: string) => Promise<void>;
  compact?: boolean;
}) {
  const [value, setValue] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const run = async (work: () => Promise<void>, then?: () => void) => {
    setBusy(true);
    setError(null);
    try {
      await work();
      then?.();
    } catch (e) {
      setError(patternRefusal(e));
    } finally {
      setBusy(false);
    }
  };
  return (
    <div className={cx('sv-patterns', compact && 'sv-patterns--compact')} data-testid="servers-patterns">
      {patterns.length === 0 && (!canEdit || !compact) && <p className="settings-hint">{t('servers.rules.alwaysAskNone')}</p>}
      {patterns.length > 0 && (
        <ul className="sv-patterns__list">
          {patterns.map((p) => (
            <li key={p}>
              <CodePreview>{p}</CodePreview>
              {canEdit && (compact
                ? (
                  <Button variant="ghost" size="xs" square disabled={busy} aria-label={t('servers.rules.removeOf', { pattern: p })}
                    data-tooltip={t('servers.rules.remove')} onClick={() => void run(() => onRemove(p))}>
                    <Icon name="x" />
                  </Button>
                )
                : (
                  <Button variant="danger" size="xs" disabled={busy} aria-label={t('servers.rules.removeOf', { pattern: p })}
                    onClick={() => void run(() => onRemove(p))}>{t('servers.rules.remove')}</Button>
                ))}
            </li>
          ))}
        </ul>
      )}
      {canEdit && (
        <form className="sv-add" onSubmit={(e) => {
          e.preventDefault();
          const v = value.trim();
          if (v === '') {
            setError(t('servers.rules.refused.empty'));
            return;
          }
          void run(() => onAdd(v), () => setValue(''));
        }}>
          <input className="settings-input" aria-label={label} placeholder={compact ? undefined : t('servers.rules.placeholder')}
            maxLength={PATTERN_MAX} value={value} onChange={(e) => setValue(e.target.value)} />
          {compact
            ? (
              <Button type="submit" variant="secondary" size="xs" square busy={busy} aria-label={t('servers.rules.add')}
                data-tooltip={t('servers.rules.add')}><Icon name="plus" /></Button>
            )
            : <Button type="submit" variant="secondary" size="sm" busy={busy}>{t('servers.rules.add')}</Button>}
        </form>
      )}
      {error !== null && <Alert tone="error" compact className="sv-sec">{error}</Alert>}
    </div>
  );
}

/** 명령 규칙 of one customer domain: the fixed rule, explained, and its "항상 승인받기" patterns. */
export function CommandRules({ name, patterns, canManage, readOnly, onPatterns }: {
  name: string;
  patterns: string[];
  canManage: boolean;
  /** The base rules' read-only list as the server names it. */
  readOnly: string[];
  onPatterns: (patterns: string[]) => void;
}) {
  const write = async (work: () => Promise<string[]>, done: string) => {
    onPatterns(await work());
    showAlert(done, 'success');
  };
  return (
    <section className="sv-rules" data-testid="servers-rules">
      <h4 className="settings-title">
        <InfoTipHead><span>{t('servers.rules.title')}</span><InfoTip text={t('servers.rules.sub')} /></InfoTipHead>
      </h4>
      <Card>
        <InfoTipHead>
          <span>{t('servers.rules.base')}</span>
          <InfoTip text={`${t('servers.rules.baseText')}\n${t('servers.rules.baseSub')}`} />
        </InfoTipHead>
        <details className="sv-rules__list">
          <summary>{t('servers.rules.show')}</summary>
          <div className="sv-rules__cmds">{readOnly.map((c) => <CodePreview key={c}>{c}</CodePreview>)}</div>
          <p className="settings-hint">{t('servers.rules.control')}</p>
        </details>
      </Card>
      <h5 className="settings-title sv-rules__ask">{t('servers.rules.alwaysAsk')}</h5>
      <PatternList patterns={patterns} canEdit={canManage} label={t('servers.rules.patternOf', { host: name })}
        onAdd={(p) => write(() => addDomainPattern(name, p), t('servers.rules.added'))}
        onRemove={(p) => write(() => removeDomainPattern(name, p), t('servers.rules.removed'))} />
    </section>
  );
}
