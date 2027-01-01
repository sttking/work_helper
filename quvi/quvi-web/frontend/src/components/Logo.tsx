import type { ImgHTMLAttributes } from 'react';
import logoOnLight from '@vendor/img/quvi_logo_blue.png';
import logoOnDark from '@vendor/img/quvi_logo_white.png';
import mark from '@vendor/img/quvi_mark.png';
import favicon from '@vendor/favicon.ico';
import { brandingImage, productName, useBranding } from '../branding';
import { useTheme } from '../theme';
import { cx } from './cx';

/** The product's own picture of each place a deployment can put its own (Settings, Name and look). */
export const FIRST_PICTURES: Readonly<Record<string, string>> = { logoLight: logoOnLight, logoDark: logoOnDark, mark, favicon };

interface Props extends Omit<ImgHTMLAttributes<HTMLImageElement>, 'src' | 'alt'> {
  /** The Q mark alone (the favicon's picture) — for a place too narrow for the word, such as the folded rail. */
  mark?: boolean;
  /** On a brand-coloured face (the signup panel): the logo that goes with the text there, whatever the theme. */
  onBrand?: boolean;
}

/** The deployment's logo, or the product's own wordmark — one for the light theme, one for the dark. The height is the screen's to set. */
export function Logo({ mark: markOnly, onBrand, className, ...rest }: Props) {
  const theme = useTheme();
  const { mark: ownMark, logoDark, logoLight, onPrimaryColor = '#ffffff' } = useBranding();
  const dark = onBrand ? onPrimaryColor === '#ffffff' : theme === 'dark';
  const own = markOnly ? ownMark : dark ? logoDark ?? logoLight : logoLight ?? logoDark;
  const src = own ? brandingImage(own) : markOnly ? mark : dark ? logoOnDark : logoOnLight;
  return <img src={src} alt={productName()} className={cx('logo', markOnly && 'logo--mark', className)} {...rest} />;
}
