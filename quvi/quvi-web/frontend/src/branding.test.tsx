import { act, cleanup, render, screen } from '@testing-library/react';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { afterEach, expect, test } from 'vitest';
import { setBranding } from './branding';
import { Logo } from './components/Logo';
import en from './i18n/en.json';
import ko from './i18n/ko.json';
import { t } from './i18n';

// The product is delivered under names a customer chooses, so its name, colour and pictures come from the deployment's
// setting everywhere a person reads them. Rule: QRG-I7

afterEach(() => {
  cleanup();
  setBranding({});
  document.documentElement.lang = '';
});

test('sentences, the logo, the favicon and the colour follow the setting, and go back when it is cleared', () => {
  render(<Logo />);
  const root = document.documentElement;
  const icon = () => document.querySelector<HTMLLinkElement>('link[rel="icon"]')?.getAttribute('href');
  const firstIcon = icon();
  expect(screen.getByAltText('QUVI')).toBeTruthy();

  act(() => setBranding({ productName: 'Acme AI', primaryColor: '#ffcc00', onPrimaryColor: '#1f2937', logoLight: 'logoLight-1.svg', favicon: 'favicon-1.ico' }));
  expect(screen.getByAltText('Acme AI').getAttribute('src')).toBe('/api/branding/images/logoLight-1.svg');
  expect(t('chat.input.footnote')).toBe("Check Acme AI's analysis against the source data.");
  expect(t('settings.mcpConnection.guide.cc.step1')).toContain('under the name acme-ai');
  expect(icon()).toBe('/api/branding/images/favicon-1.ico');
  expect(root.style.getPropertyValue('--brand')).toBe('#ffcc00');
  expect(root.dataset.brand).toBe('pale');

  act(() => setBranding({}));
  expect(icon()).toBe(firstIcon);
  expect(root.dataset.brand).toBeUndefined();
  expect(root.style.getPropertyValue('--brand')).toBe('');
});

test('the Korean particle fits the name', () => {
  document.documentElement.lang = 'ko';
  const said = (productName: string) => {
    setBranding({ productName });
    return [t('auth.consent.heading', { client: 'x' }), t('settings.mcpConnection.guide.claude.unreachable')];
  };
  for (const [name, object, toward] of [['QUVI', 'QUVI를', 'QUVI로'], ['데이터봇', '데이터봇을', '데이터봇으로'], ['한빛', '한빛을', '한빛으로'],
    ['서울', '서울을', '서울로'], ['Acme', 'Acme를', 'Acme로'], ['Spring', 'Spring을', 'Spring으로'], ['Studio 1', 'Studio 1을', 'Studio 1로']]) {
    const [heading, unreachable] = said(name);
    expect(heading).toContain(object);
    expect(unreachable).toContain(toward);
  }
});

test('no sentence and no screen writes the product name in', () => {
  // A token claim a customer's IdP sends.
  const kept = /quvi_roles/g;
  const sentences = Object.entries({ ...en, ...Object.fromEntries(Object.entries(ko).map(([k, v]) => [`${k} (ko)`, v])) })
    .filter(([key, value]) => !key.startsWith('$') && /quvi|quring|큐비|큐링/i.test(String(value).replace(kept, '')))
    .map(([key]) => key);
  expect(sentences).toEqual([]);

  const files = (dir: string): string[] => readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (name === 'vendor' || name === 'gallery') return [];
    return statSync(path).isDirectory() ? files(path) : /\.tsx?$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
  const code = files(__dirname).filter((f) => !f.endsWith('branding.ts'))
    .filter((f) => /['"`>][^'"`<\n]*\bQUVI\b(?![-_])/.test(readFileSync(f, 'utf8').replace(/\/\*[\s\S]*?\*\/|\/\/[^\n]*/g, '')));
  expect(code).toEqual([]);
});
