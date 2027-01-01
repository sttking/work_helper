import type { SVGProps } from 'react';
import { ICONS } from '@vendor/chat-js/chat/icons.js';
import adminIconsSource from '@vendor/js/common/icons.js?raw';
import { cx } from './cx';

// The glyphs are web_quvi's own, copied into src/vendor: the chat part's registry first, then the admin part's keys it
// lacks (that file is a classic script, so its source is read and the entries taken out). Add a glyph to the chat registry
// copy (`vendor/chat-js/chat/icons.js`), not here.
const ADMIN_ENTRY = /^\s+(\w+):\s*'(<svg[\s\S]*?<\/svg>)'/gm;
const GLYPHS: Record<string, string> = {
  ...Object.fromEntries([...adminIconsSource.matchAll(ADMIN_ENTRY)].map((m) => [m[1], m[2]])),
  ...ICONS,
};

const OUTER = /^<svg([^>]*)>([\s\S]*)<\/svg>$/;
const attr = (attrs: string, name: string) => new RegExp(`\\s${name}="([^"]*)"`).exec(attrs)?.[1];

export type IconName = string;

export function iconNames(): string[] {
  return Object.keys(GLYPHS).sort();
}

interface Props extends Omit<SVGProps<SVGSVGElement>, 'name'> {
  name: IconName;
  size?: 'sm' | 'lg';
  /** A name for a screen reader; without it the icon is decoration and hidden from one. */
  label?: string;
}

export function Icon({ name, size, label, className, ...rest }: Props) {
  const match = OUTER.exec(GLYPHS[name] ?? '');
  if (match === null) {
    if (import.meta.env.DEV) console.warn(`no icon named ${name}`);
    return null;
  }
  const [, attrs, inner] = match;
  return (
    <svg viewBox={attr(attrs, 'viewBox') ?? '0 0 24 24'} fill={attr(attrs, 'fill') ?? 'none'} stroke="currentColor"
      strokeWidth={attr(attrs, 'stroke-width') ?? 2} strokeLinecap={attr(attrs, 'stroke-linecap') as 'round' | undefined}
      strokeLinejoin={attr(attrs, 'stroke-linejoin') as 'round' | undefined}
      className={cx('icon', size && `icon--${size}`, className)}
      role={label ? 'img' : undefined} aria-label={label} aria-hidden={label ? undefined : true}
      dangerouslySetInnerHTML={{ __html: inner }} {...rest} />
  );
}
