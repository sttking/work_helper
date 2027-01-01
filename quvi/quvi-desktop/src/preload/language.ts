import { ipcRenderer } from "electron";
import { LANGUAGE_CHANNEL, type LanguageApi } from "../shared/language";

/** For the bridge of a local page that stays while the language changes. */
export const languageApi: LanguageApi = {
  onLanguage: (cb) => {
    ipcRenderer.on(LANGUAGE_CHANNEL, (_e, language) => cb(String(language)));
  },
};
