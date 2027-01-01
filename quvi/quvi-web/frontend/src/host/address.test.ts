// Purpose: invariant — an app's in-app address is kept in the fragment of that app's own console address, replaced in place
// rather than pushed, and only a same-origin path in plain URL characters within the length cap is ever kept or handed back:
// nothing an app reports can become a navigation outside the console.
// Rule: QAP-C4
import { afterEach, describe, expect, test } from 'vitest';
import { MAX_APP_ADDRESS_LENGTH, appAddressInHash, appAddressOf, showAppAddress } from './address';

afterEach(() => {
  window.history.replaceState(null, '', '/');
});

describe('what counts as an in-app address', () => {
  test.each([
    '/',
    '/admin/inbox',
    '/admin/code-mappings/11?columnHint=region_code#collect',
    '/admin/trace/sessions/s-1?back=%2Fadmin%2Ftrace%3Fview%3Dsession',
    "/admin/semantic-layer?table=orders&column=region_code&q=%EB%A7%A4%EC%B6%9C!$'()*+,;=:@~",
  ])('keeps %s', (address) => {
    expect(appAddressOf(address)).toBe(address);
  });

  test.each([
    ['another host, protocol-relative', '//evil.example/admin'],
    ['another host, backslash', '/\\evil.example'],
    ['a scheme', 'https://evil.example/admin'],
    ['a script', 'javascript:alert(1)'],
    ['a relative path', 'admin/inbox'],
    ['only a query', '?table=orders'],
    ['empty', ''],
    ['a space', '/admin/semantic-layer?q=a b'],
    ['a quote', '/admin/inbox"'],
    ['an angle bracket', '/admin/<b>'],
    ['a backslash later on', '/admin\\inbox'],
    ['non-ASCII left unescaped', '/admin/semantic-layer?q=매출'],
    ['a broken escape', '/admin/inbox?q=%zz'],
    ['a control character', '/admin/inbox\n'],
  ])('refuses %s', (_why, address) => {
    expect(appAddressOf(address)).toBeNull();
  });

  test('refuses anything that is not a string', () => {
    for (const value of [undefined, null, 7, ['/admin/inbox'], { address: '/admin/inbox' }]) expect(appAddressOf(value)).toBeNull();
  });

  test(`keeps ${MAX_APP_ADDRESS_LENGTH} characters and refuses one more`, () => {
    const atCap = `/${'a'.repeat(MAX_APP_ADDRESS_LENGTH - 1)}`;
    expect(appAddressOf(atCap)).toBe(atCap);
    expect(appAddressOf(`${atCap}a`)).toBeNull();
  });

  test('reads the address out of the console fragment, and nothing out of a fragment that does not hold one', () => {
    expect(appAddressInHash('#/admin/code-mappings/11?columnHint=x#collect')).toBe('/admin/code-mappings/11?columnHint=x#collect');
    expect(appAddressInHash('')).toBeNull();
    expect(appAddressInHash('#//evil.example')).toBeNull();
  });
});

describe('the console address follows the app', () => {
  test('writes the address into the fragment of the app\'s own address, in place — no step is added to back', () => {
    window.history.replaceState(null, '', '/app/admin');
    const steps = window.history.length;

    showAppAddress('admin', '/admin/code-mappings/11?columnHint=x#collect');
    expect(`${window.location.pathname}${window.location.search}${window.location.hash}`).toBe('/app/admin#/admin/code-mappings/11?columnHint=x#collect');
    showAppAddress('admin', '/admin/versions');
    expect(window.location.hash).toBe('#/admin/versions');
    expect(window.history.length).toBe(steps);
    expect(appAddressInHash(window.location.hash)).toBe('/admin/versions');
  });

  test('the console path and query stay as they were', () => {
    window.history.replaceState(null, '', '/app/admin?from=mail');
    showAppAddress('admin', '/admin/inbox');
    expect(window.location.pathname).toBe('/app/admin');
    expect(window.location.search).toBe('?from=mail');
  });

  test('an address that is not valid drops the fragment, so a refresh opens the first screen', () => {
    window.history.replaceState(null, '', '/app/admin#/admin/versions');
    showAppAddress('admin', null);
    expect(window.location.hash).toBe('');
    expect(window.location.pathname).toBe('/app/admin');
  });

  test('once the console shows another screen, nothing is written', () => {
    window.history.replaceState(null, '', '/session/s-1');
    showAppAddress('admin', '/admin/inbox');
    expect(`${window.location.pathname}${window.location.hash}`).toBe('/session/s-1');

    window.history.replaceState(null, '', '/app/hello');
    showAppAddress('admin', '/admin/inbox');
    expect(`${window.location.pathname}${window.location.hash}`).toBe('/app/hello');
  });
});
