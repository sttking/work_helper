export const FRAME_FILE_DRAG = 'quring-file-drag';

/**
 * Put into the pages drawn in a frame beside the conversation: tells the screen that files are dragged over the page, which the
 * screen cannot hear itself, and keeps the browser from opening a file let go before the screen has taken the drag over.
 */
export const FRAME_FILE_DRAG_SCRIPT = `<script>(function () {
  function files(e) { return e.dataTransfer && Array.prototype.indexOf.call(e.dataTransfer.types, 'Files') >= 0; }
  function tell(e) { if (files(e)) parent.postMessage({ type: '${FRAME_FILE_DRAG}' }, '*'); }
  function refuse(e) { if (files(e) && !e.defaultPrevented) { e.preventDefault(); e.dataTransfer.dropEffect = 'none'; } }
  addEventListener('dragenter', tell, true);
  addEventListener('dragover', tell, true);
  addEventListener('dragover', refuse);
  addEventListener('drop', refuse);
})();</script>`;
