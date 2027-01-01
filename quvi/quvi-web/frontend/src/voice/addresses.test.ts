// boundary - an address ends where the words around it go on, and the voice knows only those that came before it.
// Rule: QAP-C28
import { afterEach, expect, it, vi } from 'vitest';
import { Addresses, addressesIn } from './addresses';
import { linksNow } from '../screen/links';

afterEach(() => { document.body.innerHTML = ''; });

it('takes an address out of the words around it', () => {
  expect(addressesIn('See [a](https://a.example/x), (https://b.example/y_(z)). "https://c.example/?q=1&r=2"! https://a.example/x')).toEqual([
    'https://a.example/x', 'https://b.example/y_(z)', 'https://c.example/?q=1&r=2']);
  expect(addressesIn('no address: example.com')).toEqual([]);
});

// incident - 2026-12-29: words written right behind a link's bracket were handed to the agent as part of its address.
it('ends an address at the bracket or bold type that ends it, also with words right behind', () => {
  expect(addressesIn('[안내](https://a.example/build/prompting)입니다. (https://b.example/y_(z))와 **https://c.example/x**를')).toEqual([
    'https://a.example/build/prompting', 'https://b.example/y_(z)', 'https://c.example/x']);
  expect(addressesIn('[https://a.example/1](https://a.example/2)와 https://d.example/한글_(뜻)?a[]=1')).toEqual([
    'https://a.example/1', 'https://a.example/2', 'https://d.example/한글_(뜻)?a[]=1']);
});

it('knows an address from whatever the model was given, and no other', () => {
  const addresses = new Addresses();
  addresses.see({ cards: [{ says: { text: ['[checks](https://ci.example/7) passed'] } }] });
  addresses.see('The answer is at https://b.example/.');
  addresses.see(undefined);
  expect(addresses.unknownIn('https://ci.example/7 https://B.example https://ci.example/8')).toEqual(['https://ci.example/8']);
  addresses.see(`${window.location.origin}/app/x`);
  addresses.see('https://ci.example/7');
  expect(addresses.latest(1)).toEqual(['https://ci.example/7']);
  expect(addresses.latest(9)).toEqual(['https://b.example/', 'https://ci.example/7']);
});

// incident - a title cut short in the middle of an address stood on the screen, and the voice wrote that beginning of it as the address.
it('does not know an address from its beginning where the text was cut', () => {
  const addresses = new Addresses();
  addresses.see({ title: 'Guide: https://a.example/guide-4821?\u2026', links: ['https://a.example/guide-4821?tab=price'] });
  addresses.see('https://b.example/lo...');
  expect(addresses.unknownIn('https://a.example/guide-4821')).toEqual(['https://a.example/guide-4821']);
  expect(addresses.latest(9)).toEqual(['https://a.example/guide-4821?tab=price']);
});

it('tells where the links lead that lead out of the console', () => {
  document.body.innerHTML = '<main><a href="https://a.example/x">Guide</a><a href="https://a.example/x">again</a><a href="/apps">Apps</a><a href="mailto:a@b.example">Mail</a><a href="https://b.example/" hidden>Hidden</a></main>';
  vi.spyOn(Element.prototype, 'getBoundingClientRect').mockReturnValue({ top: 10, height: 10 } as DOMRect);
  expect(linksNow()).toEqual([{ name: 'Guide', address: 'https://a.example/x' }]);
});
