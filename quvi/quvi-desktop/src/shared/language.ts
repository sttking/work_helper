// The seam of the language between the main process and the app's pages that stay while it changes (main/language.ts).
export const LANGUAGE_CHANNEL = "language:change";

export interface LanguageApi {
  onLanguage(cb: (language: string) => void): void;
}
