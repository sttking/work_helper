/**
 * 다른 탭·창에 가 있는 사람에게 답·되물음·새 말의 도착을 브라우저 탭 제목으로 알린다. 돌아오면 원래 제목이다.
 *
 * 떠남은 숨김이거나 포커스 없음이다 — 다른 모니터에 띄운 창은 보이지만 보고 있지 않다.
 * 알림 권한·서비스 워커를 쓰지 않는다: 아무것도 묻지 않고, 인터넷 없는 배포에서도 같다.
 *
 * 도착하면 돌아올 때까지 1초마다 표시와 원래 제목을 번갈아 보인다 — 뒤에 가린 창은 작업 표시줄에서 제목 말고 눈에 띌 것이 없다
 * (q-play 의 창 주의 끌기). 표시를 단 사이에 화면이 제목을 바꾸면 그것이 새 원래 제목이다.
 */

const BLINK_MS = 1000;

/** `message` 는 사람의 말이나 시켜 둔 일의 답이다. */
export type ArrivalKind = 'answer' | 'waiting' | 'message';

export interface TabTitleEnv {
  window: Pick<Window, 'addEventListener' | 'removeEventListener' | 'setInterval' | 'clearInterval'>;
  document: Pick<Document, 'hidden' | 'hasFocus' | 'title' | 'addEventListener' | 'removeEventListener'>;
  t: (kind: ArrivalKind, title: string) => string;
}

/** 돌려준 `arrived` 로 도착을 알린다. `stop` 은 듣기를 걷는다. */
export function watchTabTitle(env: TabTitleEnv): { arrived: (kind: ArrivalKind) => void; stop: () => void } {
  const { window: win, document: doc, t } = env;
  // 표시를 단 동안의 원래 제목. 없으면 표시가 없는 것이다 — 겹쳐 달지 않게 원래 제목 위에서만 고친다.
  let baseTitle: string | null = null;
  let marked = '';
  let kind: ArrivalKind = 'answer';
  let blink: number | null = null;

  const away = () => doc.hidden || !doc.hasFocus();

  function show() {
    marked = t(kind, baseTitle ?? '');
    doc.title = marked;
  }

  function tick() {
    if (baseTitle === null) return;
    if (doc.title !== marked && doc.title !== baseTitle) {
      // 화면이 제목을 바꿨다 — 그것이 새 원래 제목이다.
      baseTitle = doc.title;
      show();
      return;
    }
    doc.title = doc.title === marked ? baseTitle : marked;
  }

  function arrived(next: ArrivalKind) {
    if (!away()) return;
    kind = next;
    if (baseTitle === null) baseTitle = doc.title;
    show();
    if (blink === null) blink = win.setInterval(tick, BLINK_MS);
  }

  function front() {
    if (away() || baseTitle === null) return;
    if (blink !== null) win.clearInterval(blink);
    blink = null;
    doc.title = baseTitle;
    baseTitle = null;
  }

  doc.addEventListener('visibilitychange', front);
  win.addEventListener('focus', front);
  return {
    arrived,
    stop: () => {
      if (blink !== null) win.clearInterval(blink);
      blink = null;
      doc.removeEventListener('visibilitychange', front);
      win.removeEventListener('focus', front);
    },
  };
}
