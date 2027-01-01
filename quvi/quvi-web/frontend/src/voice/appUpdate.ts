import { desktopShell } from '../desktop/api';
import type { VoiceTool } from './model';
import type { Done, Idle } from './talk';

// The new version the desktop app waits to go into, put in on the person's words: the same way as the button in its title bar. The voice goes
// off with it, so it says so first, and the app restarts once that was heard. What would end with it the app asks about in its own window.

const NAME = 'update_app';
export const UPDATE_TOOL: VoiceTool = {
  name: NAME,
  description: 'Restarts the desktop app into the new version it has received, as the update button in its title bar does. Only when they plainly ask for the '
    + 'app to be updated or that button to be pressed; to a question about updates, answer. It is not for data or an app on the screen. It gives whether a version waits.',
  parameters: { type: 'object', properties: {} },
};
export const isUpdate = (name: string) => name === NAME;

/** Undefined where this page cannot know: in a browser, and in the app's further windows. */
let waiting: string | null | undefined;
let follows = false;
function follow(): void {
  if (follows) return;
  follows = true;
  desktopShell()?.update?.onWaiting((version) => { waiting = version; });
}

const no = (outcome: string, error: string): Done => ({ outcome, result: { restarts: false, error }, mustSpeak: true });

export class AppUpdate {
  /** The person has just spoken, and this was not used for those words yet. */
  private asked = false;
  private due = false;

  spokenTo(): void {
    this.asked = true;
    this.due = false;
  }

  run(): Done {
    if (!this.asked) return no('not-offered', 'Only on words the person has just said. Nobody asked for it now.');
    this.asked = false;
    follow();
    if (!desktopShell()?.update) return no('none', 'They are not in the desktop app, so there is nothing to update from here. Say so.');
    if (waiting === undefined) return no('not-offered', 'This window cannot do it. They press the update button in the title bar, or ask in the main window. Say so.');
    if (waiting === null) return no('none', 'No new version has been received, so nothing is restarted. Say so.');
    this.due = true;
    return {
      outcome: 'ok', mustSpeak: true,
      result: {
        restarts: true, version: waiting,
        next: 'Say in one sentence that the app restarts into the new version now, that you go off with it, and that when a window asks they press there. It restarts once this was heard, so do not say that it is done.',
      },
    };
  }

  /** True when the app goes now, so that nothing else is begun. */
  idle(after: Idle): boolean {
    if (!this.due) return false;
    this.due = false;
    // Nothing was said of it: nobody would know why the screen goes away.
    if (after === 'nothing') return false;
    desktopShell()?.update?.restart();
    return true;
  }
}
