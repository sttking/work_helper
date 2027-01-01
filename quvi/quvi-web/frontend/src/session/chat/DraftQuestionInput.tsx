import { useRef, type ComponentProps } from 'react';
import { useDraft, writeDraft } from './drafts';
import { QuestionInput } from './QuestionInput';
import { splitQuote } from './quote';

type Props = Omit<ComponentProps<typeof QuestionInput>, 'text' | 'setText' | 'onSend' | 'quote'> & {
  draftKey: string;
  onSend: (text: string) => void;
};

// 친 글의 상태는 여기 둔다 — 대화 화면이 들고 있으면 키 하나마다 대화의 모든 줄이 다시 그려져 긴 대화에서 타이핑이 밀린다. 화면이
// 글을 읽고 바꿀 때는 drafts.ts 의 draftOf·writeDraft 를 쓴다.
export function DraftQuestionInput({ draftKey, onSend, onSendNow, ...props }: Props) {
  const [draft, setDraft, quoted] = useDraft(draftKey);
  const text = draft.slice(quoted.length);
  // 받아쓰기처럼 앞선 렌더의 setText 를 쥔 쪽도 지금의 인용 뒤에 쓴다.
  const head = useRef(quoted);
  head.current = quoted;
  // 인용은 보내는 글의 일부다 — 칸에서만 따로 선다.
  const whole = (words: string) => (head.current + words).trim();
  return <QuestionInput {...props} text={text} setText={(words) => setDraft(head.current + words)}
    quote={quoted === '' ? undefined : { text: splitQuote(quoted).quote, onRemove: () => writeDraft(draftKey, text) }}
    onSend={(expanded) => onSend(whole(expanded ?? text))} onSendNow={onSendNow && ((expanded) => onSendNow(whole(expanded)))}
    // 거둔 말은 글의 맨 앞에 선다 — 인용 앞에 서면 인용이 말 속에 묻힌다.
    onEditWaiting={quoted === '' ? props.onEditWaiting : undefined} />;
}
