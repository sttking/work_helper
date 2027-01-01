// web_quvi chat-js/chat/answer-reading.js 의 그리기 — 답 맨 위의 「이렇게 이해했어요」 줄. 답이 들고 오는 조회 기준을 칩으로
// 보이고, 칩 하나를 눌러 그 자리에서 바꿔 다시 묻게 한다. 다시 묻기는 이어서 물어보기와 같은 길(입력칸을 거친 전송)이다 — 지금 답은
// 그대로 남아 두 답을 견줄 수 있다.
import './data.css';
import { Fragment, useId, useRef, useState, type ReactNode } from 'react';
import { ICONS } from '@vendor/chat-js/chat/icons.js';
import { t } from '../../i18n';
import type { Breakdown } from './breakdown';
import { tn } from './breakdown';
import { readingOf, type Reading, type ReadingChip } from './answer-reading';

/** 줄이 답을 밀어내지 않는 만큼. 넘치는 몫은 「외 n개」 한 칩이 지고, 그 칩은 전체 보기로 간다. */
const MAX_CHIPS = 8;

interface Props {
  breakdown: Breakdown | null | undefined;
  /** 입력칸을 거쳐 바로 보낸다. */
  onAsk: (question: string) => void;
  /** 입력칸에 옮기고 멈춘다 — 값은 사람이 적고 보내기도 사람이 누른다. */
  onFill: (question: string) => void;
  /** 그 표의 「조회 정보」를 「조회 기준」 칸으로 연다. 없으면 「외 n개」·합친 쿼리 칩은 누를 수 없는 표시로만 남는다. */
  onOpenAll?: () => void;
}

/** 칩이 설 것이 없으면 그리지 않는다. */
export function AnswerReading({ breakdown, onAsk, onFill, onOpenAll }: Props) {
  const reading = readingOf(breakdown);
  if (!reading) return null;
  return <ReadingLine reading={reading} onAsk={onAsk} onFill={onFill} onOpenAll={onOpenAll} />;
}

function ReadingLine({ reading, onAsk, onFill, onOpenAll }: Omit<Props, 'breakdown'> & { reading: Reading }) {
  const popId = useId();
  const [openAt, setOpenAt] = useState<number | null>(null);
  const buttons = useRef(new Map<number, HTMLButtonElement>());
  // 문장이 `:` 로 끝나 그 뒤에 바로 적게 한 칸 띄운다.
  const fill = (question: string) => onFill(`${question} `);

  const shown = reading.chips.length > MAX_CHIPS ? reading.chips.slice(0, MAX_CHIPS - 1) : reading.chips;
  // 종류 이름은 묶음에 한 번만 단다 — 칩마다 되풀이하면 읽을 값이 같은 꼬리표 사이에 묻힌다.
  const groups: { kind: ReadingChip['kind']; key: string; items: { chip: ReadingChip; at: number }[] }[] = [];
  shown.forEach((chip, at) => {
    const last = groups[groups.length - 1];
    if (last?.kind === chip.kind) last.items.push({ chip, at });
    else groups.push({ kind: chip.kind, key: chip.key, items: [{ chip, at }] });
  });
  const rest = reading.chips.length - shown.length;
  const open = openAt === null ? null : shown[openAt];
  const close = () => setOpenAt(null);

  return (
    <section className="answer-reading" aria-label={t('chat_conversation.answerReading.title')} data-testid="answer-reading"
      onKeyDown={(e) => {
        if (e.key === 'Escape' && openAt !== null) {
          const button = buttons.current.get(openAt);
          close();
          button?.focus();
        }
      }}>
      <div className="answer-reading__head">
        <span className="answer-reading__title">{t('chat_conversation.answerReading.title')}</span>
        {reading.partial && <span className="answer-reading__partial" title={t('chat_db.qb.partial.title')}>{t('chat_db.qb.partial')}</span>}
        {reading.distinctRows && (
          <span className="answer-reading__mark" title={t('chat_db.qb.distinctRows.title')}>{t('chat_db.qb.distinctRows')}</span>
        )}
        {/* 합친 쿼리 칩만 선 줄에는 눌러서 다시 물을 칩이 없다. */}
        {reading.chips.some((chip) => chip.kind !== 'setOp') && (
          <span className="answer-reading__hint">{t('chat_conversation.answerReading.hint')}</span>
        )}
        {onOpenAll && (
          <button type="button" className="answer-reading__all" title={t('chat_conversation.answerReading.all.title')} onClick={onOpenAll}>
            {t('chat_conversation.answerReading.all')}
            <Glyph name="chevronRight" />
          </button>
        )}
      </div>
      <ul className="answer-reading__chips">
        {groups.map((group) => (
          <li key={group.items[0].at} className="answer-reading__group" role="group" aria-label={group.key}>
            <span className="answer-reading__group-key">{group.key}</span>
            {group.items.map(({ chip, at }) => chip.kind === 'setOp'
              ? <SetOpChip key={at} chip={chip} onOpenAll={onOpenAll} />
              : (
                <button key={at} type="button" ref={(el) => { if (el) buttons.current.set(at, el); else buttons.current.delete(at); }}
                  className={openAt === at ? 'reading-chip is-open' : 'reading-chip'} aria-expanded={openAt === at} aria-controls={popId}
                  title={chip.title} onClick={() => setOpenAt(openAt === at ? null : at)}>
                  <span className="reading-chip__val">{chip.text}</span>
                </button>
              ))}
          </li>
        ))}
        {rest > 0 && (
          <li>
            {/* 열 곳이 없어도 잘렸다는 것은 남긴다 — 칩이 말없이 줄면 읽은 기준이 그게 다인 줄 안다. */}
            {onOpenAll
              ? <button type="button" className="reading-chip reading-chip--add" onClick={onOpenAll}>{tn('chat_conversation.answerReading.more', rest)}</button>
              : <span className="reading-chip reading-chip--add reading-chip--rest">{tn('chat_conversation.answerReading.more', rest)}</span>}
          </li>
        )}
        <li>
          <button type="button" className="reading-chip reading-chip--add" onClick={() => fill(t('chat_conversation.answerReading.ask.add'))}>
            <Glyph name="plus" />
            {t('chat_conversation.answerReading.add')}
          </button>
        </li>
      </ul>
      <div className="reading-pop" id={popId} hidden={open === null} role="group">
        {open && popOf(open, reading, (text) => { close(); onAsk(text); }, (text) => { close(); fill(text); })}
      </div>
    </section>
  );
}

// 쿼리마다의 조건 전체는 「조회 기준」에 있다 — 이 칩에서 고쳐 다시 물으면 어느 쿼리의 것인지 정할 수 없다.
function SetOpChip({ chip, onOpenAll }: { chip: ReadingChip; onOpenAll?: () => void }) {
  const val = <span className="reading-chip__val">{chip.text}</span>;
  return onOpenAll
    ? <button type="button" className="reading-chip" title={chip.title} onClick={onOpenAll}>{val}</button>
    : <span className="reading-chip reading-chip--rest" title={chip.title}>{val}</span>;
}

/** 칩 하나의 펼침 — 고르는 것이 곧 새 질문이다(바로 보내거나, 입력칸에 넣고 멈추거나). */
function popOf(chip: ReadingChip, reading: Reading, ask: (text: string) => void, edit: (text: string) => void): ReactNode {
  const nodes: ReactNode[] = [
    <div key="name" className="reading-pop__name"><span className="reading-pop__key">{chip.key}</span>{chip.text}</div>,
  ];
  if (chip.kind === 'metric') {
    reading.used.forEach((line, i) => nodes.push(<div key={`u${i}`} className="reading-pop__desc">{line}</div>));
    if (reading.options.length > 0) {
      nodes.push(<div key="sec" className="reading-pop__sec">{t('chat_conversation.answerReading.metric.others')}</div>);
      nodes.push(
        <div key="opts" className="reading-pop__opts">
          {reading.options.map((line, i) => (
            <Option key={i} name={line} onClick={() => ask(tn('chat_conversation.answerReading.ask.metric', line))} />
          ))}
        </div>,
      );
    }
    nodes.push(<Own key="own" onClick={() => edit(t('chat_conversation.answerReading.ask.metric.edit'))} />);
  } else if (chip.kind === 'filter') {
    nodes.push(
      <div key="opts" className="reading-pop__opts">
        <Option name={t('chat_conversation.answerReading.filter.change')} hint={t('chat_conversation.answerReading.filter.change.hint')}
          onClick={() => edit(tn('chat_conversation.answerReading.ask.filter.edit', chip.text))} />
        <Option name={t('chat_conversation.answerReading.filter.remove')} hint={t('chat_conversation.answerReading.filter.remove.hint')}
          onClick={() => ask(tn('chat_conversation.answerReading.ask.filter.remove', chip.text))} />
      </div>,
    );
  } else {
    nodes.push(<Own key="own" onClick={() => edit(t('chat_conversation.answerReading.ask.groupBy.edit'))} />);
  }
  nodes.push(<div key="foot" className="reading-pop__foot">{t('chat_conversation.answerReading.foot')}</div>);
  return <>{nodes.map((node, i) => <Fragment key={i}>{node}</Fragment>)}</>;
}

function Option({ name, hint, onClick }: { name: string; hint?: string; onClick: () => void }) {
  return (
    <button type="button" className="reading-pop__opt" onClick={onClick}>
      <b>{name}</b>
      {hint && <span>{hint}</span>}
    </button>
  );
}

function Own({ onClick }: { onClick: () => void }) {
  return (
    <button type="button" className="reading-pop__own" onClick={onClick}>
      <Glyph name="edit" />
      {t('chat_conversation.answerReading.own')}
    </button>
  );
}

/** web_quvi 가 단추 끝에 끼우던 아이콘 markup 그대로 — 크기는 그 자리의 CSS 가 정한다. */
function Glyph({ name }: { name: string }) {
  return <span className="reading-glyph" aria-hidden dangerouslySetInnerHTML={{ __html: ICONS[name] ?? '' }} />;
}
