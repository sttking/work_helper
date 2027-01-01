import { describe, it } from 'vitest';
import { readScenario, runScenario, scenarioNames } from './support/scenario.js';

/** The agent reads these same files (forward-compat is a file only the agent reads). */
const SIDECAR_SKIPS = new Set(['forward-compat']);

describe('the shared orchestrator-wire examples', () => {
  for (const name of scenarioNames().filter((n) => !SIDECAR_SKIPS.has(n))) {
    it(`the sidecar plays ${name} line for line`, async () => {
      await runScenario(readScenario(name));
    });
  }
});
