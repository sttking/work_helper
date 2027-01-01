import { expect, test } from 'vitest';
import adminIconsSource from '@vendor/js/common/icons.js?raw';
import { iconNames } from './Icon';

// invariant: every icon name web_quvi draws by — the chat part's `chat-js/chat/icons.js`, the admin part's `js/common/icons.js`
// (which the Semantic Layer's `sg-icons.js` re-exports) and the refresh glyph of `shared/fragments/icon-button.html` — is a name
// `Icon` draws. The list is web_quvi's as of the copy; it is written out so that a name lost from the copies fails here.
const WEB_QUVI_ICONS = [
  'alarm', 'arrowDown', 'arrowUp', 'arrowUpDown', 'chat', 'check', 'checkCircle', 'chevronDown', 'chevronRight', 'clock', 'close',
  'code', 'columns', 'copy', 'deploy', 'diff', 'download', 'edit', 'enter', 'eye', 'file', 'fileChart', 'fileText', 'filter',
  'fitWidth', 'folder', 'globe', 'inspect', 'list', 'lock', 'logout', 'maximize', 'merge', 'minimize', 'more', 'paperclip', 'play',
  'plus', 'plusLg', 'pullRequest', 'rebase', 'redo', 'refresh', 'save', 'search', 'selectAll', 'send', 'sendLg', 'settings',
  'shieldCheck', 'siren', 'sparkle', 'stop', 'table', 'trash', 'undo', 'upload', 'user', 'users', 'version', 'versionTree',
  'warning', 'x', 'xCircle',
];

test('every web_quvi icon name is drawn by Icon', () => {
  const names = new Set(iconNames());
  expect(WEB_QUVI_ICONS.filter((n) => !names.has(n))).toEqual([]);
});

test('every glyph of the admin registry is read out of its classic script', () => {
  const admin = [...adminIconsSource.matchAll(/^\s+(\w+):\s*'<svg/gm)].map((m) => m[1]);
  expect(admin.length).toBe(adminIconsSource.match(/<svg/g)?.length);
  const names = new Set(iconNames());
  expect(admin.filter((n) => !names.has(n))).toEqual([]);
});
