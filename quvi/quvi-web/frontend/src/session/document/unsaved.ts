import { holdsUnsent } from '../../desktop/unsent';

/** 사람이 고치고 저장하지 않은 파일 — `<대화>/<이름>`. 탭을 닫아도 그림은 이 화면에 남지만, 화면을 떠나면 잃는다. */
export const unsaved = new Set<string>();

window.addEventListener('beforeunload', (e) => {
  if (unsaved.size > 0) e.preventDefault();
});

// 다른 화면에 다녀와도 그림은 남는다 — 페이지를 새로 읽을 때와 앱이 새 버전으로 스스로 넘어갈 때만 잃는다.
holdsUnsent(() => unsaved.size > 0);
