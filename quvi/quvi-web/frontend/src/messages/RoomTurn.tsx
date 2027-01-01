import type { ReactNode } from 'react';
import { t } from '../i18n';
import { Alert } from '../components/Alert';
import { answerQuestion, downloadFile, type IssuedValue } from '../session/api';
import { AnswerText } from '../session/answer/AnswerText';
import { useTypewriter } from '../session/answer/typewriter';
import { CardNo } from '../session/CardNo';
import { ConfirmationCard, type Decide } from '../session/ConfirmationCard';
import { issuedCards, useIssuedCards } from '../session/issued';
import { sessionFileReads } from '../session/document/reads';
import { SessionFile } from '../session/SessionFile';
import { linkify } from '../session/chat/linkify';
import { bubbleTextsOf } from '../session/data/data-response';
import { ConnectCards, useConsentSplit, WithConnectCards } from '../session/connect/ConnectCard';
import { noticeText } from '../session/format';
import { PlanBox } from '../session/PlanBox';
import { QuestionView } from '../session/QuestionView';
import { isThinking, withBackground, type Row, type SessionState } from '../session/reducer';
import { ToolTrace } from '../session/ToolTrace';
import { runsOf, Thinking } from '../session/turnRows';
import type { OpenFile } from './RoomPanels';
import type { AgentMessageEntry, ConfirmationEntry, NoticeEntry, PlanEntry, QuestionEntry } from '../session/types';

interface Props {
  roomId: string;
  state: SessionState;
  /** 이 턴의 id — 첫 사건이 오기 전에는 없다. */
  workflowId: string | undefined;
  /** 서버가 이 턴이 도는 중이라고 했다. */
  running: boolean;
  /** 이미 말의 줄로 선 답 — 두 번 그리지 않는다. */
  shown: ReadonlySet<string>;
  now: number;
  logOpen: boolean;
  onLog: () => void;
  /** 오른쪽 판이 지금 보이는 파일. */
  openFile: string | null;
  onOpenFile: (file: OpenFile) => void;
  /** 질문 카드에서 말로 답할 때 한 녹음의 상한 — 0 이면 마이크가 없다. */
  act: (run: () => Promise<unknown>) => Promise<boolean>;
  decide: (confirmationId: string, ...rest: Parameters<Decide> extends [string, ...infer R] ? R : never) => Promise<IssuedValue[]>;
}

/** 내가 방에서 부른 턴의 지금 — 도구, 생각, 흐르는 답, 묻는 것. 나에게만 보인다. 끝나면 답은 말의 줄이 되고 답 없이 끝난 까닭만 남는다. */
export function RoomTurn({ roomId, state, workflowId, running, shown, now, logOpen, onLog, openFile, onOpenFile, act, decide }: Props) {
  const live = running && (workflowId === undefined || state.workflowId === workflowId);
  // 한 번 보일 값이 있는 카드는 턴이 끝나 줄이 걷혀도 사람이 가져갈 때까지 남는다.
  const held = useIssuedCards(roomId);
  const holds = (r: Row) => held.some((c) => c.item.workflowId === r.workflowId && c.item.card.id === r.entry.id);
  const rows = withBackground(state.entries).filter((r) => r.workflowId === workflowId && r.entry.type !== 'userMessage' && !shown.has(r.key) && !holds(r)
    && (live || r.entry.type === 'notice' || r.entry.type === 'agentMessage'));
  const thinking = live && (workflowId === undefined || isThinking(state));

  const draw = (row: Row): ReactNode => {
    const entry = row.entry;
    switch (entry.type) {
      case 'agentMessage':
        return <Flowing text={(entry as AgentMessageEntry).text} live={live} />;
      case 'question':
        return (
          <>
            {(entry as QuestionEntry).state === 'open' && <CardNo card={entry as QuestionEntry} />}
            <QuestionView question={entry as QuestionEntry}
              onAnswer={(id, answer, parts) => void act(() => answerQuestion(roomId, id, answer, parts))} />
          </>
        );
      case 'confirmation':
        return (
          <ConfirmationCard sessionId={roomId} confirmation={entry as ConfirmationEntry} onDecide={async (id, ...rest) => {
            let issued: IssuedValue[] = [];
            if (!await act(async () => { issued = await decide(id, ...rest); })) return false;
            if (issued.length > 0) {
              issuedCards.hold(roomId, { sessionId: roomId, workflowId: row.workflowId, at: Date.now(),
                card: { ...(entry as ConfirmationEntry), state: 'approved', decidedAt: Date.now() } }, issued);
            }
            return issued;
          }} fileCard={(name, size) => {
            const save = () => downloadFile(roomId, name);
            return <SessionFile sessionId={roomId} name={name} size={size} open={openFile === name}
              onOpen={() => onOpenFile({ id: name, name, size, reads: sessionFileReads(roomId, name), download: () => void act(save), save })} />;
          }} />
        );
      case 'notice':
        return (
          <WithConnectCards text={noticeText(entry as NoticeEntry)}>
            {(text) => <Alert tone={(entry as NoticeEntry).level === 'info' ? 'neutral' : 'warning'} compact>{linkify(text)}</Alert>}
          </WithConnectCards>
        );
      case 'plan':
        return <PlanBox plan={entry as PlanEntry} />;
      default:
        return null;
    }
  };

  const drawn = runsOf(rows).map((part) => part.tools
    ? <div key={`tools-${part.rows[0].key}`}><ToolTrace rows={part.rows} live={live} now={now} open={logOpen} onOpen={onLog} /></div>
    : { key: part.rows[0].key, node: draw(part.rows[0]) });
  const parts = drawn.map((d) => ('node' in d ? d.node !== null && <div key={d.key}>{d.node}</div> : d));
  if (!thinking && held.length === 0 && parts.every((p) => p === false)) return null;
  return (
    <div className="room-turn" data-testid="room-turn">
      {(live || held.length > 0) && <p className="room-only">{t('rooms.onlyYou')}</p>}
      {parts}
      {held.map(({ item, values }) => (
        <div key={`issued-${item.workflowId}-${item.card.id}`}>
          <ConfirmationCard sessionId={roomId} confirmation={item.card as ConfirmationEntry} onDecide={async () => false} issued={values}
            onIssuedTaken={() => issuedCards.taken(roomId, item)} />
        </div>
      ))}
      {thinking && <Thinking />}
    </div>
  );
}

function Flowing({ text, live }: { text: string; live: boolean }) {
  const typed = useTypewriter(text, live);
  const bubbles = bubbleTextsOf(live ? typed : text, live);
  if (bubbles.length === 0) return null;
  return <div className="answer-bubbles">{bubbles.map((words, i) => <FlowingBubble key={i} text={words} live={live} />)}</div>;
}

function FlowingBubble({ text, live }: { text: string; live: boolean }) {
  const { text: rest, links } = useConsentSplit(text, !live);
  return (
    <>
      {rest !== '' && <div className="said-line"><div className="message-agent-content"><AnswerText text={rest} settled={!live} connect /></div></div>}
      <ConnectCards links={links} />
    </>
  );
}
