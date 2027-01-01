import { CallLines } from '../components/CallLines';
import { confirmDialog, type ConfirmOptions } from '../components/ConfirmDialog';
import { SaidLines } from '../components/Folded';
import type { AskPerson } from './tools';

/** Puts one question about an app's call to the person in the console's own dialog. */
export function askToCall(opts: ConfirmOptions): AskPerson {
  return (summary, asker, expiresIn) => new Promise((resolve) => {
    void confirmDialog(asker === 'quring' ? <CallLines head={summary[0]} lines={summary.slice(1)} />
      : <ul className="call-lines"><SaidLines lines={summary} /></ul>, {
      ...opts,
      asks: summary,
      ...(expiresIn !== undefined && { until: Date.now() + expiresIn * 1000, onExpired: () => resolve(null) }),
    }).then(resolve);
  });
}
