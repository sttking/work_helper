export const FRAME_TOUCHED = 'quring-page-touched';
export const FRAME_PRESSED = 'quring-page-pressed';
export const FRAME_FOCUSED = 'quring-page-focused';

/**
 * Put into a page of the Canvas: tells the screen that the person made something in the page — wrote in a field or drew on a
 * canvas — which would be lost with it, and that the person pressed in it, which is how they, and not its code, give it the focus.
 * It also tells when it still holds the focus a moment after getting it: when the page takes it just as the screen gives it back,
 * the screen hears of nothing and believes that it has it.
 * Values a page's own code or the agent sets are not the person's.
 */
export const FRAME_TOUCHED_SCRIPT = `<script>(function () {
  var drawing = false, WRITTEN = /^(text|email|url|tel|number|password)$/;
  function tell(type) { parent.postMessage({ type: type || '${FRAME_TOUCHED}' }, '*'); }
  addEventListener('input', function (e) {
    var t = e.target;
    if (e.isTrusted && t && (t.isContentEditable || t.tagName === 'TEXTAREA' || t.tagName === 'INPUT' && WRITTEN.test(t.type))) tell();
  }, true);
  function pressed(e) { if (e.isTrusted) tell('${FRAME_PRESSED}'); }
  addEventListener('focus', function () { setTimeout(function () { if (document.hasFocus()) tell('${FRAME_FOCUSED}'); }, 50); });
  // A finger gives the focus when it is lifted, however long it was down.
  ['pointerdown', 'pointerup', 'mousedown'].forEach(function (type) { addEventListener(type, pressed, true); });
  addEventListener('pointerdown', function (e) { drawing = e.isTrusted && !!e.target && e.target.tagName === 'CANVAS'; }, true);
  addEventListener('pointermove', function (e) { if (drawing && e.buttons) { drawing = false; tell(); } }, true);
})();</script>`;
