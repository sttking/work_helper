// web_quvi chat-js/question-prefill.js — `?q=` fills the input and is never sent: the first question must be the person's
// own, so they see the sentence and can change it before pressing send.

const MAX_LEN = 2000;

/** The question on the address, cut to the input's length; null when there is none. */
export function prefillQuestion(): string | null {
  const question = new URLSearchParams(window.location.search).get('q');
  return question ? question.slice(0, MAX_LEN) : null;
}

/** Drops `q` from the address — left there, every reload brings the question back and a shared link or referrer leaks it. */
export function dropPrefill(): void {
  const url = new URL(window.location.href);
  if (!url.searchParams.has('q')) return;
  url.searchParams.delete('q');
  window.history.replaceState(window.history.state, '', url.pathname + url.search + url.hash);
}
