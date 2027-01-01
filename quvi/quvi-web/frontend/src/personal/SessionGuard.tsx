import { useEffect, useState } from 'react';
import { t } from '../i18n';
import { SessionTimeout } from '../components/SessionTimeout';
import { showAlert } from '../components/Toast';
import { signInPath } from '../auth/token';
import { sessionClock, type ClockView } from './sessionClock';

/**
 * 셸에 하나 — 사람의 입력을 시계에 알리고, 안내 창과 만료 화면을 그린다. 시계가 서지 않은 배포(서버가 한도를 말하지 않음)에는
 * 아무것도 그리지 않는다.
 */
export function SessionGuard() {
  const [view, setView] = useState<ClockView>(sessionClock.view());

  useEffect(() => {
    const off = sessionClock.subscribe(setView);
    let timer = 0;
    let live = true;
    void sessionClock.start(() => showAlert(t('part.sessionTimeout.extended'), 'success')).then((on) => {
      if (on && live) timer = window.setInterval(() => sessionClock.tick(), 1000);
    });

    const onPointer = () => {
      const now = sessionClock.view();
      // 안내 창이 떠 있는 동안의 누르기는 그 창의 단추가 받는다 — 바깥을 눌러 저절로 연장되지 않는다.
      if (now.state === 'warn' && !now.dismissed) return;
      if (now.state === 'expired') return;
      sessionClock.touch();
    };
    const onKey = () => {
      const now = sessionClock.view();
      // 안내 창이 떠 있는 동안의 키는 SessionTimeout 이 받아 연장한다.
      if (now.state === 'expired' || (now.state === 'warn' && !now.dismissed)) return;
      sessionClock.touch();
    };
    const onStorage = (e: StorageEvent) => sessionClock.onStorage(e.key, e.newValue);
    const opts = { capture: true, passive: true } as const;
    for (const type of ['pointerdown', 'wheel', 'touchstart']) window.addEventListener(type, onPointer, opts);
    window.addEventListener('keydown', onKey, true);
    window.addEventListener('storage', onStorage);
    return () => {
      live = false;
      off();
      window.clearInterval(timer);
      for (const type of ['pointerdown', 'wheel', 'touchstart']) window.removeEventListener(type, onPointer, opts);
      window.removeEventListener('keydown', onKey, true);
      window.removeEventListener('storage', onStorage);
    };
  }, []);

  if (sessionClock.leaving || (!sessionClock.running && view.state !== 'expired')) return null;
  return (
    <SessionTimeout
      state={view.state === 'warn' && view.dismissed ? 'active' : view.state}
      secondsLeft={view.left}
      idleSeconds={sessionClock.timeout - sessionClock.warnSeconds}
      elsewhere={view.elsewhere}
      onExtend={() => void sessionClock.extend()}
      onSignOut={() => sessionClock.signOutHere()}
      onDismiss={() => sessionClock.dismiss()}
      // 세션이 이미 닫혀 이 화면은 아무것도 저장할 수 없다 — 묻지 않고 로그인으로 간다.
      onSignInAgain={() => window.location.assign(signInPath())}
    />
  );
}
