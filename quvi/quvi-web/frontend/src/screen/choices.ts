import { useEffect, type RefObject } from 'react';

// A button that opens a list to pick one of, told of and picked from as the list itself would be, without opening it. It says so with
// `data-choices`. Only for what the person can put back the same way.

/** `list` and `title` tell which one it is also when `name` is written otherwise, as another list comes or goes. */
export interface Choice { name: string; list: string; title: string; on: boolean; pick: () => void }
/** `heading` is said with each name when several lists stand under one button. */
interface List { heading: string; items: { title: string; checked: boolean; run: () => void }[] }

const lists = new WeakMap<Element, List[]>();

export function useChoices(button: RefObject<Element | null>, now: (List | null | undefined)[]): void {
  useEffect(() => { if (button.current) lists.set(button.current, now.filter((list) => !!list)); });
}

export function choicesOf(el: Element): Choice[] | undefined {
  const all = el.matches('[data-choices]') ? lists.get(el) : undefined;
  return all?.flatMap(({ heading, items }) => items.map(({ title, checked, run }) => ({ name: all.length > 1 ? `${heading}: ${title}` : title, list: heading, title, on: checked, pick: run })));
}
