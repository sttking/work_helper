import { useState, type HTMLAttributes, type ReactNode } from 'react';
import { t } from '../i18n';
import { Button } from '../components/Button';
import { cx } from '../components/cx';
import { Icon } from '../components/Icon';
import { Pill } from '../components/Pill';
import { AnswerText } from '../session/answer/AnswerText';
import { useBubbleMenu } from '../session/chat/bubbleMenu';
import { ReactionBar, type BubbleReactions } from '../session/chat/Reactions';
import { ConnectCards, useConsentSplit } from '../session/connect/ConnectCard';
import { useCopy } from '../session/chat/copy';
import { linkify } from '../session/chat/linkify';
import { saveByHand, useDownload } from '../screen/downloads';
import { bubbleTextsOf } from '../session/data/data-response';
import { QuestionEditor } from '../session/QuestionEdit';
import { PictureFile } from '../session/PictureFile';
import { ResultFile } from '../session/ResultFile';
import { SaidAt } from '../session/Said';
import { Avatar } from '../shell/avatar';
import { downloadRoomFile, readRoomFile, roomFileAddress, type Person, type RoomFile, type RoomMessage } from './api';
import { ReplyQuote } from './ReplyQuote';

const unknown = () => t('session.author.unknown');
const names = (people: Person[]) => people.map((p) => t('rooms.person', { name: p.name })).join(', ');

/** 방의 일 한 줄 — 초대, 나감, 에이전트가 읽는지. 모르는 일이면 null. */
export function eventText(m: RoomMessage): string | null {
  const who = m.authorName ?? unknown();
  switch (m.event) {
    case 'invited':
      return m.mine ? t('rooms.event.iInvited', { people: names(m.people ?? []) }) : t('rooms.event.invited', { who, people: names(m.people ?? []) });
    case 'left':
      return t('rooms.event.left', { who });
    case 'agentsClosed':
      return t('rooms.event.agentsClosed', { who });
    case 'agentsOpened':
      return t('rooms.event.agentsOpened', { who });
    default:
      return null;
  }
}

interface FileActions {
  roomId: string;
  /** 오른쪽 판이 지금 보이는 파일. */
  openFile: string | null;
  onOpenFile: (file: RoomFile) => void;
}

interface ReplyActions {
  /** 이 말에 답장한다. 답장할 수 없는 말이면 없다. */
  onReply?: () => void;
  /** 답장의 원본으로 간다. */
  onOriginal?: (id: string) => void;
}

const replying = (onReply?: () => void) => onReply && { label: t('rooms.reply'), run: onReply };

function Quoted({ message: m, onOriginal }: { message: RoomMessage; onOriginal?: (id: string) => void }) {
  if (m.replyTo === undefined) return null;
  const { id } = m.replyTo;
  return <ReplyQuote quote={m.replyTo} alone={!m.text} onOpen={onOriginal && (() => onOriginal(id))} />;
}

function RoomFileCard({ roomId, file, open, onOpen }: { roomId: string; file: RoomFile; open: boolean; onOpen: () => void }) {
  const save = () => downloadRoomFile(roomId, file);
  const at = useDownload({ what: 'file', name: file.name, open, save });
  return (
    <PictureFile name={file.name} size={file.size} source={roomFileAddress(roomId, file.id)}
      read={() => readRoomFile(roomId, file.id)} onOpen={onOpen} testId={`picture-${file.id}`} at={at}>
      <ResultFile name={file.name} size={file.size} open={open} testId={`file-${file.id}`} onOpen={onOpen} onDownload={() => saveByHand(save)} at={at} />
    </PictureFile>
  );
}

/** @param bubble 글이 없는 말의 메뉴 — 파일이 말풍선을 대신한다. */
function Files({ roomId, files, openFile, onOpenFile, bubble }: FileActions & { files: RoomFile[] | undefined; bubble?: HTMLAttributes<HTMLElement> }) {
  if (files === undefined || files.length === 0) return null;
  return (
    <div className={cx('room-files', bubble && 'bubble-touch')} {...bubble}>
      {files.map((file) => (
        <RoomFileCard key={file.id} roomId={roomId} file={file} open={openFile === file.id} onOpen={() => onOpenFile(file)} />
      ))}
    </div>
  );
}

/** 고쳤다는 표시와 시각. */
function When({ message: m }: { message: RoomMessage }) {
  return (
    <>
      {m.editedAt !== undefined && <span className="said-by" data-testid="edited">{t('rooms.edited')}</span>}
      <SaidAt at={m.at} />
    </>
  );
}

/** 내가 한 말 — 오른쪽 말풍선. 곁에 아직 읽지 않은 사람의 수와 시각이 서고, 다가가면 복사·고치기·회수가 뜬다. */
export function MyWords({ message: m, onEdit, onRecall, onReply, onOriginal, ...files }: FileActions & ReplyActions & {
  message: RoomMessage; onEdit?: (text: string) => Promise<boolean>; onRecall?: () => void;
}) {
  const [copied, copy] = useCopy();
  const [editing, setEditing] = useState(false);
  const text = m.text ?? '';
  const label = copied ? t('chat.copied') : t('chat.copy');
  const menu = useBubbleMenu(text, replying(onReply));
  const bubbled = text !== '' || m.replyTo !== undefined;
  // 에이전트를 부른 말은 그 턴의 일부라 고치거나 회수하지 못한다.
  const mayChange = m.workflowId === undefined && !m.recalled;
  if (m.recalled) {
    return (
      <div className="message-user">
        <div className="said-line said-line--mine">
          <p className="room-gone">{t('rooms.recalled')}</p>
          <div className="said-side"><SaidAt at={m.at} /></div>
        </div>
      </div>
    );
  }
  const side = (
    <div className="said-side">
      <div className="message-user-actions">
        {text !== '' && (
          <button type="button" className={cx(copied && 'is-copied')} title={label} aria-label={label} onClick={() => copy(text)}>
            <Icon name={copied ? 'check' : 'copy'} />
          </button>
        )}
        {onReply && (
          <button type="button" title={t('rooms.reply')} aria-label={t('rooms.reply')} data-testid="reply-message" onClick={onReply}>
            <Icon name="reply" />
          </button>
        )}
        {mayChange && onEdit && (
          <button type="button" title={t('rooms.edit')} aria-label={t('rooms.edit')} data-testid="edit-message" onClick={() => setEditing(true)}>
            <Icon name="edit" />
          </button>
        )}
        {mayChange && onRecall && (
          <button type="button" title={t('rooms.recall')} aria-label={t('rooms.recall')} data-testid="recall-message" onClick={onRecall}>
            <Icon name="undo" />
          </button>
        )}
      </div>
      {m.unreadBy !== undefined && (
        <span className="room-unread" title={t('rooms.unreadBy', { n: m.unreadBy })} aria-label={t('rooms.unreadBy', { n: m.unreadBy })}
          data-testid="unread-by">{m.unreadBy}</span>
      )}
      <When message={m} />
    </div>
  );
  return (
    <div className={cx('message-user', editing && 'message-user--editing')}>
      <Files files={m.files} {...files} bubble={bubbled ? undefined : menu.bubble} />
      <div className="said-line said-line--mine">
        {bubbled && (
          <div className="message-user-bubble bubble-touch" {...menu.bubble}>
            <Quoted message={m} onOriginal={onOriginal} />
            {text !== '' && <p>{linkify(text)}</p>}
          </div>
        )}
        {side}
      </div>
      {editing && onEdit && (
        <QuestionEditor original={text} note={null} label={t('rooms.edit')} sendLabel={t('part.save')} onCancel={() => setEditing(false)}
          onSend={(next) => {
            if (next === text) setEditing(false);
            else void onEdit(next).then((ok) => { if (ok) setEditing(false); });
          }} />
      )}
      <ReactionBar reactions={m.reactions} disabled align="right" />
      {menu.menu}
    </div>
  );
}

/** 남이 한 말과 에이전트의 답 — 왼쪽 말풍선. `head` 는 얼굴과 이름을 세울 줄(잇달아 한 말의 첫 줄)이고, 1:1 은 이름을 쓰지 않는다. */
export function TheirWords({ message: m, head, named, onShare, onReact, onReply, onOriginal, ...files }: FileActions & ReplyActions & {
  message: RoomMessage; head: boolean; named: boolean; onShare?: () => void; onReact?: (emoji: string, add?: boolean) => void;
}) {
  const agent = m.type === 'agent';
  const name = m.authorName ?? unknown();
  // 에이전트가 나눈 답은 말풍선 여럿이다 — 말 하나라 얼굴·답장한 원본·파일은 맨 위에, 시각은 맨 아래에 한 번 선다.
  const [first = '', ...more] = agent && !m.recalled ? bubbleTextsOf(m.text ?? '') : [m.text ?? ''];
  const whole = [first, ...more].join('\n\n');
  // 사람이 붙여 넣은 연결 주소는 카드가 아니다.
  const { text, links } = useConsentSplit(first, agent && !m.recalled);
  const bubbleReactions: BubbleReactions | undefined = !m.recalled && onReact ? {
    mine: new Set((m.reactions ?? []).filter((r) => r.mine).map((r) => r.emoji)),
    onPick: (emoji) => onReact(emoji, true),
  } : undefined;
  const menu = useBubbleMenu(m.recalled ? '' : whole, replying(onReply), undefined, bubbleReactions);
  const bubbled = text !== '' || m.replyTo !== undefined;
  const cardsOnly = !bubbled && links.length > 0;
  const time = more.length === 0 ? <When message={m} /> : undefined;
  return (
    <div className="cv-said">
      {head ? <Avatar id={agent ? 'agent' : m.authorId ?? 'unknown'} name={name} kind={agent ? 'agent' : 'person'} /> : <span className="room-indent" aria-hidden />}
      <div className="cv-said-body">
        {head && (named || agent) && (
          <div className="cv-said-meta">
            <b className="cv-author" data-testid="author">{name}</b>
            {agent && <Pill tone="blue" rounded>{t('session.author.agent')}</Pill>}
          </div>
        )}
        <Files files={m.files} {...files} bubble={bubbled || cardsOnly ? undefined : menu.bubble} />
        {!cardsOnly && <div className="said-line">
          {m.recalled ? <p className="room-gone">{t('rooms.recalled')}</p>
            : bubbled && (
              <div className={cx('message-agent-content bubble-touch', !agent && 'cv-said-text')} {...menu.bubble}>
                <Quoted message={m} onOriginal={onOriginal} />
                {agent ? text !== '' && <AnswerText text={text} settled connect /> : linkify(text)}
              </div>
            )}
          <div className="said-side">{time}</div>
        </div>}
        <ConnectCards links={links} side={cardsOnly ? time : undefined} bubble={cardsOnly ? menu.bubble : undefined} />
        {more.map((words, i) => (
          <MoreWords key={i} text={words} whole={whole} onReply={onReply} time={i === more.length - 1 ? <When message={m} /> : undefined} />
        ))}
        {!m.recalled && <ReactionBar reactions={m.reactions} onToggle={onReact && ((emoji) => onReact(emoji))} />}
        {m.onlyYou && onShare && (
          <div className="room-share">
            <span className="room-only">{t('rooms.onlyYou')}</span>
            <Button variant="secondary" size="xs" data-testid="share-answer" onClick={onShare}>{t('rooms.share')}</Button>
          </div>
        )}
      </div>
      {menu.menu}
    </div>
  );
}

/** 나뉜 답의 둘째부터의 말풍선 — 복사와 답장은 답 전체의 것이다. */
function MoreWords({ text: words, whole, time, onReply }: { text: string; whole: string; time?: ReactNode; onReply?: () => void }) {
  const { text, links } = useConsentSplit(words);
  const menu = useBubbleMenu(whole, replying(onReply));
  return (
    <>
      {text !== '' && (
        <div className="said-line">
          <div className="message-agent-content bubble-touch" {...menu.bubble}><AnswerText text={text} settled connect /></div>
          <div className="said-side">{time}</div>
        </div>
      )}
      <ConnectCards links={links} side={text === '' ? time : undefined} bubble={text === '' ? menu.bubble : undefined} />
      {menu.menu}
    </>
  );
}
