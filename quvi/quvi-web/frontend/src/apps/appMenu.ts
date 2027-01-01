import { appPath, fetchApp, type ListedApp } from '../apps';
import type { MenuEntry } from '../components/Menu';
import { showAlert } from '../components/Toast';
import { t, type StringKey } from '../i18n';
import { copyText } from '../session/chat/copy';
import { beginAsk } from '../session/chat/newApp';
import { currentHome } from '../shell/home';
import { navigate } from '../shell/router';

/** What the menu needs to know of the app; `editable` and `visibility` are the server's word, absent for an app nobody owns. */
export type MenuApp = Pick<ListedApp, 'id' | 'name' | 'editable' | 'visibility'>;

function ask(app: MenuApp, words: StringKey) {
  const at = currentHome();
  navigate(beginAsk(at.kind === 'chat' ? at.id : null, t(words, { name: app.name, id: app.id })));
}

const OPENED_BY: Record<NonNullable<MenuApp['visibility']>, StringKey> = {
  PERSONAL: 'app.link.copied.personal',
  USERS: 'app.link.copied.users',
  GROUPS: 'app.link.copied.groups',
  ALL: 'app.link.copied.all',
};

async function copyLink(app: MenuApp) {
  try {
    // Before anything is awaited: a browser lets a page write the clipboard only right after the press.
    await copyText(`${window.location.origin}${appPath(app.id)}`);
  } catch {
    showAlert(t('app.link.copyFailed'), 'error');
    return;
  }
  // The sharing may have been changed in the conversation beside the app since it was opened.
  const now = await fetchApp(app.id).catch(() => null) ?? app;
  showAlert(t(now.visibility ? OPENED_BY[now.visibility] : 'app.link.copied.shown'), 'success');
}

/**
 * The menu on an app's screen: only what this person can do with this app. `askable`: the app can be changed in a conversation,
 * which an app the product ships cannot. `onDelete` asks and deletes; the server decides again.
 */
export function appMenu(app: MenuApp, askable: boolean, onDelete: () => void): MenuEntry[] {
  const editable = app.editable === true;
  return [
    // The copy is made by the conversation, not by this press: words the person never sends leave no copy behind.
    ...(askable ? [editable
      ? { label: t('app.ask.change'), onSelect: () => ask(app, 'app.ask.change.words') }
      : { label: t('app.ask.copy'), onSelect: () => ask(app, 'app.ask.copy.words') }] : []),
    ...(askable && editable ? [{ label: t('app.ask.share'), onSelect: () => ask(app, 'app.ask.share.words') }] : []),
    { label: t('app.link.copy'), onSelect: () => void copyLink(app) },
    ...(editable ? [{ label: t('part.delete'), onSelect: onDelete, danger: true }] : []),
  ];
}
