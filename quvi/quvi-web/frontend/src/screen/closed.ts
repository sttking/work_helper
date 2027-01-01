// A room closed to agents is not there for whoever works the screen beside the person: the agent and the voice. The words of it are left out
// by `data-find="off"`, as those shown once are; its controls, files and fields by the mark here.

const CLOSED = '[data-agents="closed"]';

/** Spread on the element that draws the room, or a row or a dialog of it. */
export const agentsMark = (agentsRead: boolean) => (agentsRead ? {} : { 'data-agents': 'closed', 'data-find': 'off' });

export const isClosedToAgents = (el: Element): boolean => el.closest(CLOSED) !== null;
