/** The desktop app's word for a file this page reads itself (quvi-desktop `QuringNative.downloads`); absent in a browser and an older app. */
interface AppDownloads {
  coming?(key: string, name: string): void;
  came?(key: string, url: string | null): void;
}

let reads = 0;

/**
 * Reads a file and saves it. A link cannot carry the access token, so the page holds the whole file before the desktop app sees a
 * download: the app is told from the start, and neither restarts into a new version meanwhile nor leaves it out of its panel.
 */
export async function saveRead(name: string, read: () => Promise<Blob>): Promise<void> {
  const app = (window as { quringNative?: { downloads?: AppDownloads } }).quringNative?.downloads;
  const key = String(++reads);
  app?.coming?.(key, name);
  let blob: Blob;
  try {
    blob = await read();
  } catch (e) {
    app?.came?.(key, null);
    throw e;
  }
  saveBlob(blob, name, (url) => app?.came?.(key, url));
}

/** Saves something this page holds as a file on the person's computer. */
export function saveBlob(blob: Blob, name: string, before?: (url: string) => void): void {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = name;
  before?.(url);
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 0);
}
