// Which window a bridge call comes from. The main window holds everything the app draws over the console (the work
// space, the pickers, the download panel) and shows the notifications; any other console window of the same
// session is only a page, so it gets the platform and version and nothing it could draw or ring with, but for the row of a
// file it reads to save, which a restart would end.
import { isSameOrigin } from "./origin";

export interface BridgeSender {
  /** The call came from the page's top frame. */
  topFrame: boolean;
  /** The frame's address. */
  url: string;
  /** The page runs on the server's session partition. */
  sameSession: boolean;
  /** The page is the main window's. */
  isMainWindow: boolean;
}

/** `main` for the main window, `secondary` for any other console window, null for a page that gets no bridge. */
export type BridgeScope = "main" | "secondary" | null;

export function bridgeScope(s: BridgeSender, serverOrigin: string): BridgeScope {
  if (!s.topFrame || !s.sameSession || !isSameOrigin(s.url, serverOrigin)) return null;
  return s.isMainWindow ? "main" : "secondary";
}
