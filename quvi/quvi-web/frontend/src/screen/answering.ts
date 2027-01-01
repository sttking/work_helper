import { useEffect, useRef } from 'react';

// The answer that runs in the conversation on this page, whoever asked for it and whether by typing or by voice.

export interface Answering {
  turn: string;
  /** As the person's press on the stop button; false when the server did not take it. */
  stop: () => Promise<boolean>;
}

const offered: { current: Answering | null }[] = [];

/** @param running null while no answer runs, or while it is being stopped already */
export function useAnswering(running: Answering | null): void {
  const now = useRef(running);
  now.current = running;
  useEffect(() => {
    offered.push(now);
    return () => { offered.splice(offered.indexOf(now), 1); };
  }, []);
}

/** Of the conversation that came last, when more than one stands on the page. */
export const answeringNow = (): Answering | null => offered.at(-1)?.current ?? null;
