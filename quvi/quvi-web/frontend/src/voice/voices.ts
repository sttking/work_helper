// The voices a person may pick, by the voice model's own names for them; the server keeps the same list (`Voices.java`).

export interface Voice {
  name: string;
  /** How it is heard. */
  of: 'woman' | 'man';
  like: Like;
}

export type Like = 'bright' | 'breathy' | 'breezy' | 'casual' | 'clear' | 'easygoing' | 'even' | 'excitable' | 'firm' | 'forward' | 'friendly'
  | 'gentle' | 'gravelly' | 'informative' | 'knowledgeable' | 'lively' | 'mature' | 'smooth' | 'soft' | 'upbeat' | 'warm' | 'youthful';

export const VOICES: Voice[] = [
  { name: 'Achernar', of: 'woman', like: 'soft' },
  { name: 'Achird', of: 'man', like: 'friendly' },
  { name: 'Algenib', of: 'man', like: 'gravelly' },
  { name: 'Algieba', of: 'man', like: 'smooth' },
  { name: 'Alnilam', of: 'man', like: 'firm' },
  { name: 'Aoede', of: 'woman', like: 'breezy' },
  { name: 'Autonoe', of: 'woman', like: 'bright' },
  { name: 'Callirrhoe', of: 'woman', like: 'easygoing' },
  { name: 'Charon', of: 'man', like: 'informative' },
  { name: 'Despina', of: 'woman', like: 'smooth' },
  { name: 'Enceladus', of: 'man', like: 'breathy' },
  { name: 'Erinome', of: 'woman', like: 'clear' },
  { name: 'Fenrir', of: 'man', like: 'excitable' },
  { name: 'Gacrux', of: 'woman', like: 'mature' },
  { name: 'Iapetus', of: 'man', like: 'clear' },
  { name: 'Kore', of: 'woman', like: 'firm' },
  { name: 'Laomedeia', of: 'woman', like: 'upbeat' },
  { name: 'Leda', of: 'woman', like: 'youthful' },
  { name: 'Orus', of: 'man', like: 'firm' },
  { name: 'Puck', of: 'man', like: 'upbeat' },
  { name: 'Pulcherrima', of: 'woman', like: 'forward' },
  { name: 'Rasalgethi', of: 'man', like: 'informative' },
  { name: 'Sadachbia', of: 'man', like: 'lively' },
  { name: 'Sadaltager', of: 'man', like: 'knowledgeable' },
  { name: 'Schedar', of: 'man', like: 'even' },
  { name: 'Sulafat', of: 'woman', like: 'warm' },
  { name: 'Umbriel', of: 'man', like: 'easygoing' },
  { name: 'Vindemiatrix', of: 'woman', like: 'gentle' },
  { name: 'Zephyr', of: 'woman', like: 'bright' },
  { name: 'Zubenelgenubi', of: 'man', like: 'casual' },
];

/** Shown before the others: calm ones, that are easy to follow for a while. */
const FIRST = ['Kore', 'Despina', 'Sulafat', 'Charon', 'Schedar', 'Iapetus'];

/** The first few, and the one in use wherever it stands. */
export function firstVoices(used: string): Voice[] {
  return VOICES.filter((v) => FIRST.includes(v.name) || v.name === used);
}
