import { describe, expect, test, vi } from 'vitest';
import { MAX_LINK_CHARS, openAppLink, readAppLink } from './link';

describe('readAppLink', () => {
  test('an absolute http or https address passes, as the browser will open it', () => {
    expect(readAppLink({ url: ' https://example.com/a b?x=1#h ' })).toEqual({ url: 'https://example.com/a%20b?x=1#h' });
    expect(readAppLink({ url: 'http://example.com' })).toEqual({ url: 'http://example.com/' });
  });

  test('anything else is refused with a reason', () => {
    for (const url of ['javascript:alert(1)', 'data:text/html,x', 'blob:https://example.com/1', 'file:///x', 'mailto:a@b.c',
      'https://u:p@example.com/', '//example.com', 'example.com', '', '  ', null, 5, 'https://example.com/' + 'a'.repeat(MAX_LINK_CHARS)]) {
      expect(readAppLink({ url })).toHaveProperty('refused');
    }
    expect(readAppLink(undefined)).toHaveProperty('refused');
  });
});

describe('openAppLink', () => {
  test('opens only once the person approves', async () => {
    const open = vi.fn();
    expect(await openAppLink('https://example.com/', async () => false, open)).toBe('declined');
    expect(open).not.toHaveBeenCalled();
    expect(await openAppLink('https://example.com/', async () => true, open)).toBe('opened');
    expect(open).toHaveBeenCalledWith('https://example.com/');
  });
});
