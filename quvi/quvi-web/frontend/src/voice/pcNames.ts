import { t } from '../i18n';
import type { AppWindow } from '../screen/windows';
import type { Spoken } from './agent';
import type { Line } from './said';

// A deployment may keep the names of the PC's files and folders from the agent. Once the voice was told some, what it says and hands on goes
// to the server twice, as it is and without them, and the server takes the one the deployment's setting allows.

let told: string[] = [];

/** Shorter ones would take ordinary words with them. */
const MIN = 2;
const EXTENSION = /\.[A-Za-z0-9]{1,5}$/;
const PARTS = /[\\/·,:;()\n]+|\s{2,}/;
/** Between the letters of a name a voice may put a space where the PC has a mark, or none. */
const LOOSE = /[\s_.\-]+/g;

const written = (text: string) => text.normalize('NFC').trim();
const textsOn = (one: AppWindow) => [...one.lines, ...one.buttons.map((b) => b.name), ...(one.choices ?? []).map((c) => c.name)].map(written);

/** The voice is told `asked`, where `plain` is the same window without the names. */
export function namesTold(plain: AppWindow, asked: AppWindow): void {
  const known = textsOn(plain);
  const around = known.join('\n');
  const lines = textsOn(asked).filter((one) => !known.includes(one));
  const parts = lines.flatMap((line) => line.split(PARTS)).map(written).filter((part) => !around.includes(part));
  told = [...new Set([...told, ...lines, ...parts, ...parts.map((part) => part.replace(EXTENSION, ''))])]
    .filter((name) => name.replace(LOOSE, '').length >= MIN).sort((a, b) => b.length - a.length);
}

export const namesKnown = (): readonly string[] => told;
/** The page before this one had told them, or, with none, no model knows any more. */
export function knowNames(names: readonly string[]): void {
  told = [...names];
}

/** A line of the voice from then on may hold one, in whatever words. */
export function flagged(line: Line): Line {
  if (line.by === 'you' && told.length > 0) line.names = true;
  return line;
}

export const linesWithout = <L extends { text: string }>(lines: (L & { names?: true })[]): L[] =>
  lines.map(({ names, ...line }) => (names ? { ...line, text: t('voice.namesLeftOut') } : line) as unknown as L);

export function textWithout(text: string): string {
  return told.reduce((left, name) => {
    const letters = [...name.replace(LOOSE, '')].map((c) => c.replace(/[$()*+?[\\\]^{|}]/g, '\\$&'));
    return left.replace(new RegExp(letters.join('[\\s_.\\-]*'), 'giu'), t('voice.nameLeftOut'));
  }, text.normalize('NFC'));
}

/** @param without the same, made with nothing the voice said */
export const withBoth = (request: Spoken, without: () => string): Spoken => (told.length === 0 ? request
  : { ...request, withoutPcNames: { text: textWithout(request.text), spoken: without() } });
