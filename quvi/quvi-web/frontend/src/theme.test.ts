import { afterEach, expect, test, vi } from 'vitest';

afterEach(() => {
  delete document.documentElement.dataset.theme;
  delete document.documentElement.dataset.palette;
  vi.resetModules();
});

async function themeModule() {
  vi.resetModules();
  return import('./theme');
}

test('the first value is the one the server baked into <html data-theme>', async () => {
  document.documentElement.dataset.theme = 'dark';
  expect((await themeModule()).getTheme()).toBe('dark');
});

test('without a baked value the page is light, whatever the browser prefers', async () => {
  vi.stubGlobal('matchMedia', () => ({ matches: true }));
  try {
    const { getTheme } = await themeModule();
    expect(getTheme()).toBe('light');
    expect(document.documentElement.dataset.theme).toBe('light');
  } finally {
    vi.unstubAllGlobals();
  }
});

test('a palette says light or dark to whatever draws in those two alone, and leaves nothing behind', async () => {
  document.documentElement.dataset.theme = 'dark';
  document.documentElement.dataset.palette = 'nord';
  const { getTheme, getThemeId, setTheme } = await themeModule();
  expect([getThemeId(), getTheme()]).toEqual(['nord', 'dark']);

  setTheme('solarized-light');
  expect({ ...document.documentElement.dataset }).toMatchObject({ theme: 'light', palette: 'solarized-light' });

  setTheme('light');
  expect(document.documentElement.dataset.theme).toBe('light');
  expect(document.documentElement.dataset.palette).toBeUndefined();
});
