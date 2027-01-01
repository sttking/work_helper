import { useRef } from 'react';
import { TagLabels } from './personTags';

/** 태그가 든 글을 고치는 입력칸 — `shown` 을 칸에 보이고, 칸의 새 글은 고친 뒤의 커서와 함께 `write` 로 준다. */
export function useTagLabels(text: string, setText: (text: string) => void): {
  shown: string; write: (shown: string, caret?: number) => void; labels: TagLabels;
} {
  const ref = useRef<TagLabels>(null);
  const labels = (ref.current ??= new TagLabels());
  // 받아쓰기처럼 앞선 렌더의 `write` 를 쥔 쪽도 지금의 글을 고친다.
  const now = useRef(text);
  now.current = text;
  return { shown: labels.shown(text), write: (shown, caret) => setText(labels.edited(now.current, shown, caret)), labels };
}
