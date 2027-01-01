import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { render } from '@testing-library/react';
import { expect, test } from 'vitest';
import { LUCIDE } from '@vendor/lucide/icons.js';
import { APP_ICONS, AppIcon } from './AppIcon';

// boundary: an app's icon is saved by the agent and drawn here — every name the agent takes has a drawing and a colour, and a name
// it does not know (an older manifest's) is drawn as an app with none, never as an empty tile.
const SHARED = JSON.parse(readFileSync(resolve(process.cwd(), '../../contracts/fixtures/app-icons.json'), 'utf8')) as string[];

test('every icon name the agent takes has a colour and a drawing', () => {
  expect([...APP_ICONS].sort()).toEqual([...SHARED].sort());
  expect(Object.keys(LUCIDE).sort()).toEqual([...SHARED].sort());
});

test('an app with no icon, or one this screen has no drawing for, shows the first letter of its name', () => {
  const drawn = (icon?: string) => render(<AppIcon icon={icon} name=" 식대 신청" />).container;
  expect(drawn('utensils').querySelector('svg')).not.toBeNull();
  expect(drawn('utensils').textContent).toBe('');
  for (const none of [undefined, '', 'wave']) {
    expect(drawn(none).querySelector('svg')).toBeNull();
    expect(drawn(none).textContent).toBe('식');
  }
});
