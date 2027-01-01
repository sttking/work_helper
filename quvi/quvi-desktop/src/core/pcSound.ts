// Whether a page's request to capture is answered: with the sound of the PC, or with one window the person picks.

/** From macOS 14.2 on the system gives a program the sound of others; before that Electron has no way to it without the screen. */
const MAC_DARWIN = [23, 2] as const;

export function canHearPc(platform: string, release: string): boolean {
  if (platform === "win32") return true;
  if (platform !== "darwin") return false;
  const [major = 0, minor = 0] = release.split(".").map(Number);
  return major > MAC_DARWIN[0] || (major === MAC_DARWIN[0] && minor >= MAC_DARWIN[1]);
}

/** Only the console's own page, for its sound, and only on the person's press. */
export function hearsPc(request: { audioRequested: boolean; userGesture: boolean }, isConsole: boolean): boolean {
  return isConsole && request.audioRequested && request.userGesture;
}

/** The same page, for a picture alone: the person then picks the window. */
export function seesWindow(request: { audioRequested: boolean; videoRequested: boolean; userGesture: boolean }, isConsole: boolean): boolean {
  return isConsole && request.videoRequested && !request.audioRequested && request.userGesture;
}
