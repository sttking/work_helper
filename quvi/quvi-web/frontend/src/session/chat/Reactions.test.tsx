import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';

afterEach(cleanup);
import { useBubbleMenu } from './bubbleMenu';
import { DEFAULT_REACTIONS, glyphOf, ReactionBar, type MessageReaction } from './Reactions';

function DemoBubble({ reactions, onPick }: { reactions?: MessageReaction[]; onPick?: (emoji: string) => void }) {
  const menu = useBubbleMenu(
    '안녕하세요',
    undefined,
    undefined,
    onPick ? { mine: new Set((reactions ?? []).filter((r) => r.mine).map((r) => r.emoji)), onPick } : undefined,
  );
  return (
    <div>
      <div data-testid="bubble" {...menu.bubble}>안녕하세요</div>
      <ReactionBar reactions={reactions} onToggle={onPick} />
      {menu.menu}
    </div>
  );
}

describe('Reactions', () => {
  it('shows all 6 default emojis on right-click and picks one', () => {
    const onPick = vi.fn();
    render(<DemoBubble onPick={onPick} />);
    fireEvent.contextMenu(screen.getByTestId('bubble'));
    for (const emoji of DEFAULT_REACTIONS) {
      expect(screen.getByRole('button', { name: glyphOf(emoji) })).toBeTruthy();
    }
    expect(DEFAULT_REACTIONS.map(glyphOf)).toEqual(['❤️', '✅', '👍', '😄', '😢', '🔥']);
    fireEvent.click(screen.getByRole('button', { name: '👍' }));
    expect(onPick).toHaveBeenCalledWith('thumbsup');
  });

  it('renders reaction chips with count, hover names, and toggles on click', () => {
    const onPick = vi.fn();
    const reactions: MessageReaction[] = [
      { emoji: 'heart', count: 2, mine: true, people: [{ id: 'u1', name: '김지영' }, { id: 'u2', name: '박민수' }] },
      { emoji: 'thumbsup', count: 1, mine: false, people: [{ id: 'u2', name: '박민수' }] },
    ];
    render(<DemoBubble reactions={reactions} onPick={onPick} />);
    const heart = screen.getByRole('button', { name: /❤️ 2/ });
    expect(heart.getAttribute('title')).toBe('김지영, 박민수');
    expect(heart.getAttribute('aria-pressed')).toBe('true');
    fireEvent.click(heart);
    expect(onPick).toHaveBeenCalledWith('heart');
  });

  it('right-click emoji is add-only and does not remove an already-reacted emoji, while chip click toggles it', () => {
    const onPick = vi.fn();
    const reactions: MessageReaction[] = [
      { emoji: 'thumbsup', count: 1, mine: true, people: [{ id: 'u1', name: '김지영' }] },
    ];
    render(<DemoBubble reactions={reactions} onPick={onPick} />);
    fireEvent.contextMenu(screen.getByTestId('bubble'));
    fireEvent.click(screen.getByRole('button', { name: '👍' }));
    expect(onPick).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole('button', { name: /👍 1/ }));
    expect(onPick).toHaveBeenCalledWith('thumbsup');
  });

  it('hides reaction count when showCount is false (solo agent conversation)', () => {
    const reactions: MessageReaction[] = [
      { emoji: 'fire', count: 1, mine: true, people: [{ id: 'u1', name: '김지영' }] },
    ];
    render(<ReactionBar reactions={reactions} showCount={false} />);
    const chip = screen.getByRole('button', { name: /🔥 1/ });
    expect(chip.textContent).toBe('🔥');
  });
});
