// When what a meeting's window shows has become something else. Shared material stands still for a while and then turns; faces, a cursor and
// a strip of cameras move all the time. So only the places that stand still are compared, with what they showed when a picture was last kept.

export const WIDE = 160;
export const HIGH = 90;
/** The brightness of each of {@link WIDE} by {@link HIGH} places, 0 to 255. */
export type Look = Uint8ClampedArray;

/** A place that differs by more than this shows something else; less is the noise of a compressed picture. */
const DIFFERS = 16;
/** At least so much of the window must stand still, or something is just moving into it. */
const STILL = 0.5;
/**
 * Places are counted by tiles of so many each way. Pages of text are all mostly paper, and few places differ between two of them; but those
 * are spread over the window, where a line that is typed fills one row of tiles.
 */
const TILE = 10;
/** A tile in which so many places differ shows something else; fewer is an edge that was drawn a little otherwise. */
const IN_TILE = 2;
/** So much of the tiles that stand still must differ to be another scene. */
const TURNED = 0.16;
/** So many scenes are remembered, so that a page that is shown again is known again. */
const REMEMBERED = 60;

const differs = (a: Look, b: Look, at: number) => Math.abs(a[at] - b[at]) > DIFFERS;
const tileOf = (at: number) => Math.floor(at / WIDE / TILE) * (WIDE / TILE) + Math.floor((at % WIDE) / TILE);

/** Whether two looks show the same, as far as the places in `still` tell. */
function isSame(a: Look, b: Look, still: number[]): boolean {
  const seen = new Map<number, { still: number; differ: number }>();
  for (const at of still) {
    const tile = tileOf(at);
    const count = seen.get(tile) ?? { still: 0, differ: 0 };
    count.still++;
    if (differs(a, b, at)) count.differ++;
    seen.set(tile, count);
  }
  const tiles = [...seen.values()].filter((tile) => tile.still >= (TILE * TILE) / 2);
  return tiles.filter((tile) => tile.differ >= IN_TILE).length < tiles.length * TURNED;
}

export class Scenes {
  private before: Look | null = null;
  private kept: { look: Look; name: string }[] = [];
  private now: string | null = null;

  /** @returns null while it is the scene that was there, a name when one kept before is shown again, and `new` when it is to be kept */
  next(look: Look): { again: string } | 'new' | null {
    const { before } = this;
    this.before = look;
    if (!before) return null;
    const still = Array.from(look.keys()).filter((at) => !differs(before, look, at));
    if (still.length < look.length * STILL) return null;
    const isLike = (other: Look) => isSame(other, look, still);
    const current = this.kept.find(({ name }) => name === this.now);
    if (current && isLike(current.look)) return null;
    const known = this.kept.find((k) => isLike(k.look));
    if (known) {
      this.now = known.name;
      return { again: known.name };
    }
    return 'new';
  }

  keep(look: Look, name: string): void {
    this.kept = [...this.kept.slice(1 - REMEMBERED), { look, name }];
    this.now = name;
  }
}
