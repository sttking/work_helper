// How the voice speaks, whichever voice it is. The model takes no setting for it: it is told so before all else.
// Only tones that measure apart from plain are here: "distinct" was as slow as calm and no different otherwise.

/** The server keeps the same list (`UserSettingService.java`). */
export const TONES = ['plain', 'calm', 'bright', 'fast'] as const;
export type Tone = (typeof TONES)[number];

const HOW: Record<Tone, string> = {
  plain: '',
  calm: 'calmly and slowly, in a low, soft and even tone, and with a clear pause after each sentence',
  bright: 'brightly and cheerfully, in a high, lively and smiling tone',
  fast: 'fast, much faster than people usually talk, without pausing between words or sentences',
};

export const isTone = (tone: unknown): tone is Tone => TONES.includes(tone as Tone);

/** Stands before the other instructions: after them it is hardly heard. */
export const toneWords = (tone: Tone): string => (HOW[tone] ? `How you speak, in every sentence: ${HOW[tone]}. Never speak of this.\n` : '');
