import { carriesFiles } from '../session/chat/attachments';

/** A file let go where nothing takes it is opened by the browser, in place of this screen or in a new tab. Nothing happens instead. */
export function refuseStrayFiles(): void {
  const refuse = (e: DragEvent) => {
    if (e.defaultPrevented || !carriesFiles(e.dataTransfer)) return;
    // The browser's own file field takes a dropped file without any handler.
    if (e.target instanceof HTMLInputElement && e.target.type === 'file') return;
    e.preventDefault();
    if (e.dataTransfer) e.dataTransfer.dropEffect = 'none';
  };
  window.addEventListener('dragover', refuse);
  window.addEventListener('drop', refuse);
}
