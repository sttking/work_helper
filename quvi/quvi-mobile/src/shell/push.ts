import { PermissionsAndroid, Platform } from "react-native";
import { push } from "../../modules/push";
import { keepOpened, keptOpened } from "./store";

export const HAS_PUSH: boolean = push !== null;

export interface Phone {
  key: string;
  name: string;
  canShow: boolean;
}

/** This phone, as the server is to know it. Asks once an installation whether notifications may be shown. */
export async function phoneFor(server: string): Promise<Phone | null> {
  if (push === null) return null;
  if (!push.canShow() && Number(Platform.Version) >= 33 && push.firstAsk("notifications")) {
    await PermissionsAndroid.request("android.permission.POST_NOTIFICATIONS").catch(() => null);
  }
  return { key: push.keyFor(server), name: push.phoneName, canShow: push.canShow() };
}

/** The server took the phone: the link is held from now on, and asked to be let live while the phone sleeps. */
export function holdLink(): void {
  if (push === null) return;
  push.start();
  if (push.canShow() && push.firstAsk("awake")) push.askToStayAwake();
}

/** The app turns to another server, or this one has no notifications. */
export function leaveLink(): void {
  push?.stop();
}

/** Whether this press was not followed before. */
export async function firstPress(n: string): Promise<boolean> {
  if ((await keptOpened()) === n) return false;
  await keepOpened(n);
  return true;
}
