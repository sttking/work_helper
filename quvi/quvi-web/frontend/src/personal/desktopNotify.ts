/**
 * 브라우저 알림 — 확인할 메시지나 답이 오면 OS 알림으로도 알린다. 이 브라우저에서 켠 사람에게만이다(값은 localStorage — 권한 자체가
 * 브라우저마다라 서버에 둘 값이 아니다).
 *
 * 큐비 탭이 하나는 떠 있어야 온다 — 탭이 닫혀도 오는 Web Push 는 브라우저 회사의 push 서버를 거쳐서 에어갭 배포에서 못 쓴다.
 * 알림에 싣는 것은 왔다는 것과 건수뿐이다. 대화 제목·말은 싣지 않는다 — OS 알림 센터는 화면보다 오래, 더 넓게 보인다.
 */

import { productName } from '../branding';
import { desktopShell } from '../desktop/api';
import { navigate } from '../shell/router';

const KEY = 'quviDesktopNotify';

export type TurnOnResult = 'on' | 'denied' | 'unsupported';

export function supported(): boolean {
  return typeof window !== 'undefined' && 'Notification' in window && window.isSecureContext;
}

export function isOn(): boolean {
  try {
    return supported() && Notification.permission === 'granted' && window.localStorage.getItem(KEY) === '1';
  } catch {
    return false;
  }
}

/** 권한을 묻는다 — 사람이 누른 click 안에서 불러야 브라우저가 묻는 창을 띄운다. */
export async function turnOn(): Promise<TurnOnResult> {
  if (!supported()) return 'unsupported';
  const permission = await Promise.resolve(Notification.requestPermission());
  if (permission !== 'granted') return 'denied';
  try {
    window.localStorage.setItem(KEY, '1');
  } catch {
    // 저장소가 막힌 브라우저는 켤 수 없다 — 다음 확인에서 꺼짐으로 읽힌다.
  }
  return 'on';
}

export function turnOff(): void {
  try {
    window.localStorage.removeItem(KEY);
  } catch {
    // 위와 같다.
  }
}

/** 새것이 왔다 — 켜져 있고 사람이 이 탭을 보고 있지 않으면 `body` 로 알린다. 누르면 `path` 가 열린다. */
export function notifyArrival(body: string, path?: string): void {
  if (!isOn() || document.hasFocus()) return;
  show(body, path);
}

// 앱의 둘째 창은 `notify` 가 있어도 아무것도 하지 않는다 — 앱의 테마를 맡는 `workspace` 는 첫 창에만 있다.
function appNotify() {
  const app = desktopShell();
  return app?.notify !== undefined && app.workspace !== undefined ? app.notify.bind(app) : null;
}

/** 에이전트의 부름을 이 창에서 울릴 수 있는가 — 앱은 제 알림을 쓰므로 브라우저 알림을 켜지 않아도 된다. */
export function canCall(): boolean {
  return desktopShell() === null ? isOn() : appNotify() !== null;
}

/**
 * 에이전트가 불렀다 — 누르면 `path` 가 열린다. 앱에서는 닫아 숨긴 창도 앞으로 온다. 부름마다 제 알림이다: 하나만 울리는 것은 서버가
 * 정하므로, 뒤에 온 것이 아직 보지 못한 앞의 부름을 지우지 않게 한다.
 */
export function notifyCall(callId: string, body: string, path: string): void {
  const tag = `call-${callId}`;
  const native = appNotify();
  if (native !== null) native({ title: productName(), body, url: path, tag });
  else if (isOn()) show(body, path, tag);
}

function show(body: string, path?: string, tag = 'arrival'): void {
  // tag 가 같으면 OS 가 앞의 것을 갈아 끼운다 — 탭을 여럿 띄운 사람이 같은 알림을 여러 장 받지 않는다.
  const note = new Notification(productName(), { body, tag });
  note.onclick = () => {
    window.focus();
    if (path !== undefined) navigate(path);
    note.close();
  };
}
