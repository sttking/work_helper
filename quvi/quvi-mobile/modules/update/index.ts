import { requireOptionalNativeModule } from "expo";

interface Update {
  /** Looks for a newer version of the app at the server and receives it, with the page's own sign-in. `user`: whose log it goes to. */
  look(server: string, user: string | null): void;
  /** What the page said last: whether the app may be ended without losing anything of the person's. */
  settled(clear: boolean): void;
  /** The page is to be asked anew what it holds, and the answer given to `settled`: Android's question waits for it. */
  addListener(event: "askPage", heard: () => void): { remove(): void };
}

/** Null where the app cannot replace itself: iOS lets no app install another. */
export const update = requireOptionalNativeModule<Update>("QuringUpdate");
