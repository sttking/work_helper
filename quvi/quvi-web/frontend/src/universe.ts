/**
 * How a Universe is named on quring's screens. quring keeps no Universe names (they are the data surface's), so a
 * Universe goes by its id in the form the Users screen already uses — `#7` under a "Universe" heading, `Universe #7` where no
 * heading says what the number is.
 */
export const universeMark = (id: number) => `#${id}`;

export const universeName = (id: number) => `Universe ${universeMark(id)}`;

/** `#7, #8` — empty for none, so the caller picks its own placeholder. */
export const universesText = (ids: readonly number[]) => ids.map(universeMark).join(', ');
