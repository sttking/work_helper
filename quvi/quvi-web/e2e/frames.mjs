/**
 * Keeps a sandboxed page in the process of the page around it. Chromium gives it one of its own, and the mouse, the drag and the window
 * size that Playwright makes up then miss it now and then: a press lands on the frame instead of in it, a move over it is heard by
 * nobody, and the page inside is told a height the frame never had. A real mouse and a real window do none of that.
 */
export const FRAMES_TOGETHER = '--disable-features=IsolateSandboxedIframes';
