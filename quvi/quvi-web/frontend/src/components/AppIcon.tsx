import { LUCIDE } from '@vendor/lucide/icons.js';
import { cx } from './cx';
import type { PillTone } from './Pill';

// The colour is the icon's, not the app's: it says which kind of work the drawing stands for, so apps of one kind read
// together and an app's colour changes only when its icon does.
const BY_TONE: Record<Exclude<PillTone, 'neutral'>, readonly string[]> = {
  blue: ['chart-column', 'chart-line', 'chart-pie', 'gauge', 'table', 'target', 'kanban', 'code', 'database', 'server', 'bug', 'wrench', 'settings',
    'shield-check', 'lock', 'search', 'globe', 'bot', 'sparkles', 'rocket'],
  green: ['wallet', 'receipt', 'credit-card', 'banknote', 'calculator', 'landmark'],
  red: ['calendar', 'calendar-check', 'alarm-clock', 'clock', 'bell', 'heart-pulse'],
  purple: ['users', 'user', 'contact', 'handshake', 'message-square', 'mail', 'megaphone', 'headset'],
  indigo: ['presentation', 'graduation-cap', 'book-open', 'file-text', 'clipboard-list', 'list-checks', 'folder', 'newspaper', 'signature', 'scale',
    'briefcase', 'languages', 'lightbulb'],
  amber: ['utensils', 'coffee', 'gift', 'party-popper', 'trophy', 'star', 'plane', 'car', 'map-pin', 'building-2', 'house', 'factory', 'warehouse',
    'package', 'truck', 'shopping-cart', 'image', 'music', 'palette', 'sun', 'leaf'],
};
const TONES = new Map(Object.entries(BY_TONE).flatMap(([tone, names]) => names.map((name) => [name, tone] as const)));

/** The icons an app may have — the same names the conversation's tools take. */
export const APP_ICONS: readonly string[] = [...TONES.keys()];

type Size = 'sm' | 'md' | 'lg';

function Glyph({ name }: { name: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round"
      dangerouslySetInnerHTML={{ __html: LUCIDE[name] }} />
  );
}

/**
 * An app's icon. One with none, or with a name this screen has no drawing for, shows the first letter of its name on a
 * plain tile: the folded rail shows nothing but this, and one drawing for all of them would not tell them apart.
 */
export function AppIcon({ icon, name, size }: { icon?: string | null; name: string; size?: Size }) {
  const tone = icon ? TONES.get(icon) : undefined;
  return (
    <span className={cx('app-icon', size && `app-icon--${size}`, tone && `app-icon--${tone}`)} aria-hidden>
      {icon && tone ? <Glyph name={icon} /> : [...name.trim()][0]?.toUpperCase() ?? '?'}
    </span>
  );
}

/** A Skill beside apps — the same tile, one drawing for every Skill: a Skill has no icon of its own. */
export function SkillIcon({ size }: { size?: Size }) {
  return <span className={cx('app-icon', size && `app-icon--${size}`)} aria-hidden><Glyph name="book-open" /></span>;
}
