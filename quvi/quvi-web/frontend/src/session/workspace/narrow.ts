// web_quvi shared/narrow.js — 폰 폭(≤767px). chat-css 의 `@media (max-width: 767px)` 와 같은 값이다(workspace.css).
const QUERY = '(max-width: 767px)';

export const NARROW = {
  get matches(): boolean {
    return typeof window.matchMedia === 'function' && window.matchMedia(QUERY).matches;
  },
  addEventListener(type: 'change', fn: () => void): void {
    if (typeof window.matchMedia === 'function') window.matchMedia(QUERY).addEventListener?.(type, fn);
  },
};
