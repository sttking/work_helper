import { currentLang } from '../i18n';

/** The language of the person's screen, by its English name, as the voice model is told it. */
export function screenLanguage(): string {
  const lang = currentLang();
  return new Intl.DisplayNames(['en'], { type: 'language' }).of(lang) ?? lang;
}

/** What a text that makes the model speak unasked says of the language: such a text is in English, and the person may not have spoken yet. */
export function inTheirLanguage(): string {
  return `in ${screenLanguage()}, or in the language the person speaks to you if that is another`;
}
