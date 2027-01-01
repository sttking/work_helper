import { useEffect, useState } from 'react';
import { cx } from '../components/cx';
import { t } from '../i18n';
import * as api from './api';
import { MyContextModal } from './MyContextModal';

interface Line {
  text: string;
  warn: string;
  closed: boolean;
  /** Nothing of mine is on: the line offers to write one instead of saying what loads. */
  invites: boolean;
}

/** What the line last was in a conversation — undefined before any was read. */
let before: Line | null | undefined;

const invitation = (): Line => ({ text: t('myContext.status.add'), warn: '', closed: false, invites: true });

/** What the line says — null when it was not read, or nothing of mine is on where nothing of mine would load. */
function lineOf(o: api.Overview | null): Line | null {
  if (o === null) return null;
  const on = o.personal.filter((i) => i.on);
  if (on.length === 0) return o.personalLoads ? invitation() : null;
  // 켜진 「모든 질문」 항목은 이름으로, 「특정 질문」 항목은 개수로 — 후자는 질문마다 실릴지가 갈려 이름을 늘어놓으면 지금 실린 것처럼 읽힌다.
  const memories = on.filter((i) => i.kind === 'MEMORY').map((i) => i.name);
  const skills = on.filter((i) => i.kind === 'SKILL').length;
  const parts = memories.length > 0 ? [memories.join(', ')] : [];
  if (skills > 0) parts.push(t('myContext.status.conditional', { n: skills }));
  const ids = new Set(on.map((i) => i.id));
  const notLoading = o.notLoading.filter((n) => ids.has(n.id)).map((n) => n.name);
  // 닫혀 있으면 서버는 항목별 판정을 비워 보낸다 — 켜진 것 전부가 실리지 않는다.
  const warn = !o.personalLoads ? t('myContext.status.closed')
    : notLoading.length ? t('myContext.status.notLoading', { names: notLoading.join(', ') }) : '';
  return { text: parts.join(' · '), warn, closed: !o.personalEnabled, invites: false };
}

/**
 * 입력창 아래 한 줄 — web_quvi question-input 의 #myContextStatus. 지금 내 턴에 함께 실리는 것과, 켜 두었는데 실리지 않는 상태를
 * 창을 열지 않아도 보인다(ACC-I4). 설정 창 안에만 두면 켜 둔 것을 잊거나 실리지 않는 것을 모른 채 답을 읽는다. 누르면 내 컨텍스트 창이 열린다.
 * 개인 컨텍스트가 닫혀 있어도 켜진 것이 있으면 선다 — 숨기면 켜 둔 것이 실리지 않는 줄을 모른다.
 * 켜 둔 것이 없으면 같은 자리가 「내 컨텍스트 더하기」 다 — 이 창을 여는 자리가 여기뿐이라, 비우면 처음 쓰는 사람이 창에 닿지 못한다.
 * 적어도 실리지 않을 곳(닫힌 배포, 닿지 않는 Universe)에서는 권하지 않는다.
 * 내가 닿지 않는 Universe(`universeId`)의 대화에는 실리지 않는다.
 * `known` 이 false 면 대화의 Universe 를 아직 모른다. 읽기 전과 메시지 방(`blank`)에서는 대화에 마지막으로 선 줄의 자리만 보이지 않게
 * 지킨다 — 입력창이 두 화면에서 같은 높이에 서고, 줄이 늦게 와도 튀지 않는다. 아직 선 줄이 없으면 한 줄을 지킨다: 거의 늘 한 줄이 선다.
 */
export function MyContextStatus({ universeId, known = true, blank = false }: { universeId?: number; known?: boolean; blank?: boolean }) {
  // undefined: 아직 읽지 않았다.
  const [overview, setOverview] = useState<api.Overview | null | undefined>(undefined);
  const [open, setOpen] = useState(false);

  useEffect(() => {
    if (!known || (blank && before !== undefined)) return;
    let live = true;
    // 못 읽으면 줄을 세우지 않는다 — 대화는 그대로 쓸 수 있다.
    const read = () => api.overview(universeId).then((o) => live && setOverview(o), () => live && setOverview(null));
    void read();
    const off = api.onMyContextChanged(() => void read());
    return () => {
      live = false;
      off();
    };
  }, [universeId, known, blank]);

  const read = overview !== undefined;
  const own = lineOf(overview ?? null);
  useEffect(() => { if (read && !blank) before = own; });
  const unseen = blank || !read;
  const status = !unseen ? own : before !== undefined ? before : read ? own : invitation();
  if (status === null && !open) return null;
  return (
    <>
      {status !== null && (
        <button type="button" className={cx('my-context-status', status.closed && 'my-context-status--closed')}
          data-blank={unseen || undefined} data-testid={unseen ? undefined : 'my-context-status'}
          title={status.invites ? t('myContext.lead') : status.text + (status.warn ? ` — ${status.warn}` : '')}
          // 배포가 개인 컨텍스트를 껐으면 줄이 알리기만 한다 — 열어 봐야 등록도 거절되는 창이다.
          onClick={() => { if (!status.closed) setOpen(true); }}>
          {!status.invites && <span className="my-context-status__label">{t('myContext.title')}</span>}
          <span className="my-context-status__text">{status.text}</span>
          {status.warn && <span className="my-context-status__warn" data-testid={unseen ? undefined : 'my-context-status-warn'}>{status.warn}</span>}
        </button>
      )}
      {open && <MyContextModal onClose={() => setOpen(false)} />}
    </>
  );
}
