import { t } from '../../i18n';
import './reactions.css';

/** 기본 공감 6종 — 서버와 주고받는 것은 이름이고, 그림 문자는 화면만 안다. */
const GLYPHS: Record<string, string> = { heart: '❤️', check: '✅', thumbsup: '👍', smile: '😄', cry: '😢', fire: '🔥' };
export const DEFAULT_REACTIONS: readonly string[] = Object.keys(GLYPHS);

/** 모르는 이름은 이름 그대로 보인다. */
export const glyphOf = (name: string): string => GLYPHS[name] ?? name;

export interface MessageReactionPerson {
  id: string;
  name: string;
}

export interface MessageReaction {
  /** 공감의 이름. */
  emoji: string;
  count: number;
  mine?: boolean;
  people?: MessageReactionPerson[];
}

export interface BubbleReactions {
  mine?: Set<string>;
  /** 메뉴는 달기만 한다 — 떼는 것은 말풍선 아래 칩이다. */
  onPick: (emoji: string) => void;
}

/** 말풍선 아래에 붙는 공감 칩 줄. 호버 시 누른 사람을 보이고, 누르면 토글한다. */
export function ReactionBar({ reactions, onToggle, disabled, align = 'left', showCount = true }: {
  reactions?: MessageReaction[];
  onToggle?: (emoji: string) => void;
  disabled?: boolean;
  align?: 'left' | 'right';
  showCount?: boolean;
}) {
  if (!reactions || reactions.length === 0) return null;
  return (
    <div className={align === 'right' ? 'msg-reactions is-right' : 'msg-reactions'} role="group" aria-label={t('chat.reactions')}>
      {reactions.map((r) => {
        const who = (r.people ?? []).map((p) => p.name).filter(Boolean).join(', ');
        const canClick = !disabled && onToggle !== undefined;
        return (
          <button
            key={r.emoji}
            type="button"
            className={r.mine ? 'msg-reaction-chip is-mine' : 'msg-reaction-chip'}
            disabled={!canClick}
            title={who || undefined}
            aria-label={who ? `${glyphOf(r.emoji)} ${r.count} (${who})` : `${glyphOf(r.emoji)} ${r.count}`}
            aria-pressed={!!r.mine}
            onClick={() => canClick && onToggle(r.emoji)}
          >
            <span className="msg-reaction-emoji">{glyphOf(r.emoji)}</span>
            {showCount && <span className="msg-reaction-count">{r.count}</span>}
          </button>
        );
      })}
    </div>
  );
}
