import type { ReactNode } from 'react';
import { t } from '../i18n';
import { Button } from './Button';
import { cx } from './cx';
import { Icon } from './Icon';

export interface VersionBarOption {
  value: string;
  label: string;
}

interface Props {
  options: VersionBarOption[];
  value: string;
  onChange: (value: string) => void;
  /** A line over the screen; without it the bar sticks to the bottom of a sidebar. */
  top?: boolean;
  /** Says only that this is not main (`branch`) or that it is what runs (`deployed`) — the select already says the name. */
  badge?: { tone: 'branch' | 'deployed'; label: ReactNode };
  /** A Branch name gets copied into MCP and chat, and a select's text cannot be selected. */
  onCopy?: () => void;
  /** main has moved on since this Branch was made. */
  onRebase?: () => void;
  /** Opens the diff — merging without seeing what goes into main is not offered. */
  onMerge?: () => void;
  disabled?: boolean;
}

/**
 * Which version (main or a Branch) the person works on now. Translation is turned off on the whole bar: it holds only
 * product words and Branch names, and a translated name would no longer match the one copied elsewhere.
 */
export function VersionBar({ options, value, onChange, top, badge, onCopy, onRebase, onMerge, disabled }: Props) {
  return (
    <div className={cx('version-bar', top && 'version-bar--top')} translate="no">
      <div className="version-bar__inner">
        <span className="version-bar__icon"><Icon name="version" /></span>
        <select className="version-bar__select" aria-label={t('part.versionBar.current')} value={value} disabled={disabled}
          onChange={(e) => onChange(e.target.value)}>
          {options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
        {onCopy && (
          <button type="button" className="version-bar__copy" aria-label={t('part.versionBar.copyName')} data-tooltip={t('part.versionBar.copyName')} onClick={onCopy}>
            <Icon name="copy" />
          </button>
        )}
        {badge && <span className={cx('version-bar__badge', `version-bar__badge--${badge.tone}`)}>{badge.label}</span>}
        {onRebase && (
          <Button variant="secondary" size="xs" className="version-bar__rebase" title={t('part.versionBar.behindMainTitle')} onClick={onRebase}>
            <span className="version-bar__badge version-bar__badge--behind">{t('part.versionBar.behindMain')}</span>{t('part.versionBar.rebase')}
          </Button>
        )}
        {onMerge && (
          <Button variant="primary" size="xs" className="version-bar__merge" title={t('part.versionBar.mergeTitle')} onClick={onMerge}>
            <span className="version-bar__merge-icon" aria-hidden="true"><Icon name="diff" /></span>{t('part.versionBar.merge')}
          </Button>
        )}
      </div>
    </div>
  );
}
