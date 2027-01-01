import {
  useEffect, useLayoutEffect, useRef, useState, type ChangeEvent, type ClipboardEvent, type KeyboardEvent, type ReactNode,
  type RefObject,
} from 'react';
import { t } from '../../i18n';
import { AttachmentChip, AttachmentChipList } from '../../components/AttachmentChip';
import { Button } from '../../components/Button';
import { cx } from '../../components/cx';
import { showAlert } from '../../components/Toast';
import { Avatar } from '../../shell/avatar';
import type { FileItem, Member } from '../types';
import { admit, admitToRoom, isImage, pastedFiles, type AttachmentLimits, type Held } from './attachments';
import { moves } from '../../motion';
import { ComposerQuote } from './ComposerQuote';
import { CARET_AFTER, COMPOSER_RESIZED, moveFrom, standing, stopMotion } from './composerMotion';
import { activePasteTokens, expandPastes, normalizePastedText, shouldFoldPaste } from './long-paste';
import { footnoteBefore, type ScreenWords } from './screenText';
import { useRotation } from './starter-questions';
import { entersNow, enterSends } from './enterKey';
import { personTag } from './personTags';
import { memberName, tagQuery, usePeopleOffer, type Offered } from './usePeopleOffer';
import { useTagLabels } from './useTagLabels';
import { useFileDrop } from './useFileDrop';

// web_quvi templates/chat/fragments/question-input.html + chat-js/chat/question-input.js: one pill — attach · input · submit —
// and the footnote under it. Enter sends, Shift+Enter is a new line, an IME composition never sends. While a turn runs the
// submit is the stop button until something is written; then it sends into that turn. Ctrl/Cmd+Enter has that turn take it now.

interface Props {
  /** What is written, people tagged in it included — the box shows each tag as `@name`. */
  text: string;
  setText: (text: string) => void;
  onSend: (text?: string) => void;
  /** The conversation has nothing in it yet — the placeholder asks the first question. */
  empty: boolean;
  /** Who is in this conversation or room — offered first after `@`. Empty means there is no mention button; anyone else is still found by typing. */
  members: Member[];
  /** A turn is running: with nothing written the submit stops it, with something written it sends into it. */
  running: boolean;
  /** The stop was sent and the turn has not ended yet. */
  stopping: boolean;
  onStop: () => void;
  /** This deployment gives the conversation a workspace — without it there is no attach button. */
  canAttach: boolean;
  /** Image attachment is open to the person (CW-I20) — closed, an image is refused by every way in. */
  images?: boolean;
  /** Asks again whether image attachment is open — the answer read on opening may have changed, or not have come. */
  recheckImages?: () => Promise<boolean>;
  /** Shows the data opened by hand and opens the list to fill it from — absent where there is no workspace or nothing to pick. */
  openData?: { label: string; run: () => void };
  /** What the deployment lets a conversation hold; absent until the server has said it. */
  attachmentLimits?: AttachmentLimits;
  /** The chips for the next message; an image picked in this visit carries its thumbnail. */
  attached: (FileItem & { thumbUrl?: string })[];
  /** Files already carried by an earlier message — no chip here, but they stay in the conversation and count toward the limits. */
  kept?: Held[];
  /** Files still uploading — they count toward the limits as the chips beside them do. */
  uploading: Held[];
  onAttach: (files: File[]) => void;
  /** Files were refused for want of room while the conversation holds some — the list to take them out of opens with the reasons. */
  onNoRoom?: (reasons: string[]) => void;
  /** Takes the chip down — the file leaves the conversation. */
  onDetach: (name: string) => void;
  /** 올리는 중인 카드의 × — 없으면 올리는 중에는 ×가 없다. */
  onCancelUpload?: (held: Held) => void;
  /** Takes the last waiting message back into the input (↑) — absent when none can be taken back. */
  onEditWaiting?: () => void;
  /** Sends what is written and has the running answer take it now, with what already waits (Ctrl/Cmd+Enter) — absent while none runs. */
  onSendNow?: (text: string) => void;
  /** Turned inside the empty input of an empty conversation; Tab with nothing written fills in the one showing. */
  starterQuestions?: string[];
  /** 답할 모델·생각 수준 칩(ModelPicker) — 입력칸 뒤, 보내기 앞에 선다. */
  chip?: ReactNode;
  /** 무엇에 답하는지 — 입력칸 위의 줄. */
  answering?: ReactNode;
  /** 쓰는 말 앞에 함께 갈 인용 — 입력 상자 안 맨 위에 한 줄로 선다. */
  quote?: { text: string; onRemove: () => void };
  inputRef: RefObject<HTMLTextAreaElement | null>;
  submitRef: RefObject<HTMLButtonElement | null>;
  /** The line under the input that says what of mine loads into this turn (MyContextStatus). */
  status?: ReactNode;
  /** The Universe's own words for the hint and the footnote (CW-I22) — until `ready` both show nothing; absent, the product wording. */
  words?: ScreenWords;
  /** The talk of people — its own hint, files of any kind that go to the others, and the footnote's room without its words. */
  room?: { hint: string; /** `members` is everyone in it — a person found beyond them is marked as outside. */ whole?: boolean };
}

const NONE: string[] = [];

export function QuestionInput(props: Props) {
  const { text: written, setText: setWritten, onSend, empty, members, running, stopping, onStop, canAttach, attached, uploading, onDetach } = props;
  const { shown: text, write: setText, labels } = useTagLabels(written, setWritten);
  const questions = empty ? props.starterQuestions ?? NONE : NONE;
  const guideShown = questions.length > 0;
  const { current, leaving } = useRotation(questions);
  const area = props.inputRef;
  const words = props.words;
  // 문구를 알기 전에는 한 칸 띄어쓰기 — 제품 문구가 먼저 보였다가 바뀌지 않게.
  const emptyHint = words === undefined ? t('chat.input.placeholder') : words.ready ? words.inputHint ?? t('chat.input.placeholder') : ' ';
  const picker = useRef<HTMLInputElement>(null);
  // What stands when a recheck comes back — files and choices may have changed meanwhile; null once the input is gone.
  const latest = useRef<Props | null>(props);
  useLayoutEffect(() => { latest.current = props; });
  useEffect(() => () => { latest.current = null; }, []);
  const [multiline, setMultiline] = useState(false);
  // 붙여넣은 긴 글 — 입력창에는 표시만 두고 글은 여기 둔다. 보낼 때나 칩을 누를 때 표시 자리에 펼친다.
  const pastesRef = useRef(new Map<string, string>());
  const pasteSeqRef = useRef(0);
  const [caret, setCaret] = useState(0);
  const [pick, setPick] = useState(0);
  // The picker stands only while the input has focus, the text before the caret is `@name…`, and Escape has not closed it.
  const [open, setOpen] = useState(false);
  const query = open ? tagQuery(text.slice(0, caret)) : undefined;
  const options = usePeopleOffer(members, query);
  const picking = options.length > 0;

  const writing = text.trim() !== '' || attached.length > 0;
  const stopMode = stopping || (running && !writing);
  const submitLabel = stopping ? t('chat.input.stopping') : stopMode ? t('chat.input.stopEsc') : undefined;

  // The height the input was last given — null before the first.
  const given = useRef<string | null>(null);

  function autoResize(smooth = false) {
    const el = area.current;
    const words = el?.parentElement;
    const box = el?.closest<HTMLElement>('.question-form');
    if (!el || !words || !box) return;
    const was = standing(box, words);
    // The box keeps its height while the input is measured: were it to give way, the conversation above would be laid out taller for
    // that moment and lose where it was scrolled to.
    const kept = box.style.height;
    box.style.height = `${box.offsetHeight}px`;
    el.style.height = 'auto';
    const cs = getComputedStyle(el);
    const maxHeight = parseFloat(cs.getPropertyValue('--chat-input-max-height')) * 16 || 192;
    const oneLine = Math.max(parseFloat(cs.minHeight) || 0,
      (parseFloat(cs.lineHeight) || 0) + (parseFloat(cs.paddingTop) || 0) + (parseFloat(cs.paddingBottom) || 0));
    // An empty input is always one line — scrollHeight counts a wrapped placeholder, and a narrow pill would then flip
    // between the pill and the box forever.
    const isEmpty = !el.value;
    const wasTall = box.classList.contains('is-multiline');
    // Back to the pill only when emptied — measured again at the wider width it would fit one line and flip back.
    // Under a quote the words have the row to themselves, empty or not.
    const tall = latest.current?.quote !== undefined || (!isEmpty && (wasTall || el.scrollHeight > oneLine + 1));
    // Now, not at the next draw: the taller box is wider for the words, and is measured at that width.
    box.classList.toggle('is-multiline', tall);
    setMultiline(tall);
    const contentHeight = isEmpty ? oneLine : el.scrollHeight;
    const height = `${Math.min(contentHeight, maxHeight)}px`;
    el.style.height = height;
    el.style.overflowY = contentHeight > maxHeight ? 'auto' : 'hidden';
    box.style.height = kept;
    const same = given.current === height && wasTall === tall;
    const first = given.current === null;
    given.current = height;
    if (same) return;
    stopMotion(box);
    takeCaret();
    if (smooth && !first && moves() && typeof box.animate === 'function') {
      moveFrom(was, box, words, oneLine);
      if (!wasTall) leaveCaret(el, words);
    }
    box.dispatchEvent(new CustomEvent(COMPOSER_RESIZED, { bubbles: true, detail: { smooth } }));
  }

  const ghost = useRef<HTMLElement | null>(null);
  const takeCaret = () => {
    ghost.current?.remove();
    ghost.current = null;
    if (area.current) area.current.style.caretColor = '';
  };
  /** A new line under the only one: the caret stays at the end of the words while they go up, and goes to its line when they stand. */
  function leaveCaret(el: HTMLTextAreaElement, words: HTMLElement) {
    const said = el.value.slice(0, el.selectionStart);
    if (document.activeElement !== el || !said.endsWith('\n') || said.indexOf('\n') !== said.length - 1) return;
    const cs = getComputedStyle(el);
    const pen = document.createElement('canvas').getContext('2d');
    if (!pen) return;
    pen.font = cs.font;
    const mark = document.createElement('i');
    mark.className = 'question-caret';
    mark.setAttribute('aria-hidden', 'true');
    mark.style.left = `${parseFloat(cs.paddingLeft) + pen.measureText(said.slice(0, -1)).width}px`;
    ghost.current = mark;
    words.append(mark);
    el.style.caretColor = 'transparent';
    mark.animate([{ opacity: 1 }, { opacity: 1 }], CARET_AFTER).onfinish = takeCaret;
  }
  useEffect(() => () => ghost.current?.remove(), []);

  // Emptied, it stands at its size at once: the conversation glides to what was sent then, and each frame of the box's motion lays the
  // page out anew, which made that glide late.
  useLayoutEffect(() => autoResize(text !== ''), [text]);

  // The quote's row changes the box's height, not the input's.
  const quote = props.quote;
  const tellResized = () => area.current?.closest('.question-form')?.dispatchEvent(
    new CustomEvent(COMPOSER_RESIZED, { bubbles: true, detail: { smooth: false } }));
  const hadQuote = useRef(false);
  useLayoutEffect(() => {
    if (quote === undefined && !hadQuote.current) return;
    hadQuote.current = quote !== undefined;
    autoResize();
    tellResized();
  }, [quote?.text]);

  // Wrapping changes with the width too; measured only on input, a height built while narrow stays after widening.
  useEffect(() => {
    const el = area.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    let lastWidth = 0;
    const observer = new ResizeObserver(([entry]) => {
      const width = entry.contentRect.width;
      if (!width || width === lastWidth) return;
      lastWidth = width;
      requestAnimationFrame(() => autoResize());
    });
    observer.observe(el);
    return () => observer.disconnect();
    // autoResize reads only the element and setMultiline, so binding it once is enough.
  }, [area]);

  useEffect(() => {
    const el = area.current;
    // 다른 칸에 치고 있으면 커서를 빼앗지 않는다 — 단축키로 연 작업창의 검색 칸이 이 화면보다 먼저 선다.
    if (document.activeElement?.matches('input, textarea')) return;
    el?.focus({ preventScroll: true });
    // A text that stands on arrival (a kept draft, a `?q=` question) is continued, not overwritten from its start.
    el?.setSelectionRange(el.value.length, el.value.length);
  }, [area]);

  // Picked, pasted and dropped files pass the same gate (web_quvi AttachmentManager.add); a refusal is a toast.
  function take(files: File[]) {
    if (!props.room && !props.images && props.recheckImages && files.some(isImage)) {
      void props.recheckImages().catch(() => false).then((images) => { if (latest.current) judge(latest.current, files, images); });
    } else {
      judge(props, files, props.images === true);
    }
  }

  function judge(now: Props, files: File[], images: boolean) {
    const held = [...(now.kept ?? []), ...now.attached, ...now.uploading];
    const { accepted, refused, noRoom } = now.room ? { ...admitToRoom(files, held, now.attachmentLimits), noRoom: NONE }
      : admit(files, held, images, now.attachmentLimits);
    const listed = now.onNoRoom && held.length > now.uploading.length ? noRoom : NONE;
    refused.filter((reason) => !listed.includes(reason)).forEach((reason) => showAlert(reason, 'error'));
    if (listed.length > 0) now.onNoRoom?.(listed);
    if (accepted.length > 0) now.onAttach(accepted);
  }

  // The picker lists images only where they are taken; asking on the way in lets the next opening list them.
  function openPicker() {
    if (!props.room && !props.images) void props.recheckImages?.().catch(() => false);
    picker.current?.click();
  }

  const dropMark = useFileDrop(canAttach, area, take);

  function submit(send: (text: string) => void = onSend) {
    const expanded = expandPastes(written, pastesRef.current);
    pastesRef.current.clear();
    send(expanded);
  }

  function expandPasteToken(token: string) {
    const content = pastesRef.current.get(token);
    if (content === undefined) return;
    pastesRef.current.delete(token);
    setText(text.split(token).join(content));
    requestAnimationFrame(() => area.current?.focus());
  }

  function onPaste(e: ClipboardEvent<HTMLTextAreaElement>) {
    const data = e.clipboardData;
    if (!data) return;
    if (canAttach) {
      const files = pastedFiles(data);
      if (files.length > 0) {
        // A webpage or document selection carrying both text and an inline <img> should still paste its text into the input;
        // only suppress the default text paste for standalone files, screenshots, or "copy image".
        const hasRichText = !!data.getData('text/plain') && !!data.getData('text/html');
        if (!hasRichText) {
          e.preventDefault();
          take(files);
          return;
        }
        if (props.images || props.room) take(files);
      }
    }
    const plain = data.getData('text/plain');
    if (!plain || !shouldFoldPaste(plain)) return;
    e.preventDefault();
    const normalized = normalizePastedText(plain);
    const token = `[${t('session.paste.token', { n: ++pasteSeqRef.current, chars: normalized.length.toLocaleString() })}]`;
    pastesRef.current.set(token, normalized);
    const start = e.currentTarget.selectionStart ?? text.length;
    const end = e.currentTarget.selectionEnd ?? text.length;
    const next = text.slice(0, start) + token + text.slice(end);
    const nextCaret = start + token.length;
    setText(next, nextCaret);
    setCaret(nextCaret);
    requestAnimationFrame(() => area.current?.setSelectionRange(nextCaret, nextCaret));
  }

  function insert(member: Offered) {
    const put = member.kind === 'person' ? personTag(member.id, memberName(member)) : `@${memberName(member)}`;
    const next = labels.replaced(written, caret - (query?.length ?? 0) - 1, caret, `${put} `);
    const nextCaret = labels.shown(next).length - (text.length - caret);
    setWritten(next);
    setCaret(nextCaret);
    setPick(0);
    setOpen(false);
    requestAnimationFrame(() => {
      area.current?.focus();
      area.current?.setSelectionRange(nextCaret, nextCaret);
    });
  }

  function onKeyDown(e: KeyboardEvent<HTMLTextAreaElement>) {
    // The mention picker has the keys first while it stands — except a key that ends a Hangul syllable, which is the IME's.
    if (picking && !e.nativeEvent.isComposing && e.keyCode !== 229) {
      if (e.key === 'ArrowDown') setPick((p) => (p + 1) % options.length);
      else if (e.key === 'ArrowUp') setPick((p) => (p - 1 + options.length) % options.length);
      else if (e.key === 'Enter' || e.key === 'Tab') insert(options[Math.min(pick, options.length - 1)]);
      else if (e.key === 'Escape') setOpen(false);
      else return;
      e.preventDefault();
      return;
    }
    // Tab 은 입력이 비어 있고 채울 질문이 있을 때만 가로챈다 — 그 밖의 Tab·Shift+Tab 은 포커스를 옮기고, 한글 조합 중에는 건드리지 않는다.
    if (e.key === 'Tab') {
      if (e.shiftKey || e.altKey || e.ctrlKey || e.metaKey || e.nativeEvent.isComposing || e.keyCode === 229) return;
      if (e.currentTarget.value !== '' || !guideShown) return;
      e.preventDefault();
      const filled = questions[current];
      setText(filled);
      const el = e.currentTarget;
      requestAnimationFrame(() => el.setSelectionRange?.(filled.length, filled.length));
      return;
    }
    // ↑ 는 입력칸이 비었을 때만 가로챈다 — 글이 있으면 커서의 것이다.
    if (e.key === 'ArrowUp' && e.currentTarget.value === '' && props.onEditWaiting && !(e.shiftKey || e.altKey || e.ctrlKey || e.metaKey)
      && !e.nativeEvent.isComposing && e.keyCode !== 229) {
      e.preventDefault();
      props.onEditWaiting();
      return;
    }
    if (props.onSendNow && entersNow(e)) {
      e.preventDefault();
      if (uploading.length === 0) submit(props.onSendNow);
      return;
    }
    if (enterSends(e)) {
      e.preventDefault();
      if (writing && uploading.length === 0) submit();
    }
  }

  function startMention() {
    const at = area.current?.selectionStart ?? text.length;
    const head = text.slice(0, at);
    const sep = head === '' || /\s$/.test(head) ? '' : ' ';
    const pos = at + sep.length + 1;
    setText(`${head}${sep}@${text.slice(at)}`, pos);
    setCaret(pos);
    setPick(0);
    setOpen(true);
    requestAnimationFrame(() => {
      area.current?.focus();
      area.current?.setSelectionRange(pos, pos);
    });
  }

  const addItems: AddItem[] = [
    ...(canAttach ? [{ id: 'questionAttachBtn', label: t('chat.input.attach'), run: openPicker }] : []),
    ...(props.openData ? [{ id: 'questionOpenDataBtn', ...props.openData }] : []),
  ];

  return (
    <div id="questionInputArea" className="chat-input-area">
      {dropMark}
      <div>
        <div className="question-input-area">
          {picking && (
            // The Menu part's list look only — a listbox, so focus and arrows stay with the input. The picked row's fill
            // hangs on aria-selected in the Menu part.
            <ul className="menu__list menu__list--up menu__list--start cv-mention" role="listbox" aria-label={t('mention.label')}
              data-testid="mention-list">
              {options.map((m, i) => (
                <li key={m.id} className="menu__item cv-mention-item" role="option" aria-selected={i === pick}
                  onMouseDown={(e) => { e.preventDefault(); insert(m); }}>
                  <Avatar id={m.id} name={m.name} kind={m.kind} />
                  <span className="cv-mention-name">
                    <b>{memberName(m)}</b>
                    <span className="menu__desc">{m.kind === 'agent' ? t('mention.agent') : [m.id, ...(m.also ?? [])].join(' · ')}</span>
                    {props.room?.whole && m.kind === 'person' && !m.here && <span className="menu__desc">{t('mention.outside')}</span>}
                  </span>
                </li>
              ))}
            </ul>
          )}
          {props.answering}
          {(attached.length > 0 || uploading.length > 0) && (
            <div id="questionAttachments">
              <AttachmentChipList data-testid="attached">
                {attached.map((f) => (
                  <AttachmentChip key={f.name} name={f.name} size={f.size} kind={f.thumbUrl ? 'image' : 'document'}
                    thumbUrl={f.thumbUrl} onRemove={() => onDetach(f.name)} />
                ))}
                {uploading.map((u) => <AttachmentChip key={`up-${u.name}`} name={u.name} sub={t('session.attach.uploading')} uploading
                  onRemove={props.onCancelUpload && (() => props.onCancelUpload?.(u))} />)}
              </AttachmentChipList>
            </div>
          )}
          {activePasteTokens(text, pastesRef.current).length > 0 && (
            <AttachmentChipList data-testid="paste-chips">
              {activePasteTokens(text, pastesRef.current).map((token) => (
                <AttachmentChip key={token} name={token.slice(1, -1)} badge={t('session.paste.badge')}
                  sub={pastesRef.current.get(token)?.split('\n')[0].slice(0, 60)} title={t('session.paste.expandHint')}
                  onOpen={() => expandPasteToken(token)} />
              ))}
            </AttachmentChipList>
          )}
          <div className={cx('question-form', multiline && 'is-multiline')} id="questionForm"
            data-testid="question-form">
            {quote && <ComposerQuote key={quote.text} text={quote.text} onFold={tellResized}
              onRemove={() => { quote.onRemove(); area.current?.focus(); }} />}
            {addItems.length > 0 && <ComposerAdd items={addItems} />}
            {canAttach && (
              <input
                ref={picker}
                type="file"
                multiple
                hidden
                data-testid="attach-input"
                onChange={(e: ChangeEvent<HTMLInputElement>) => {
                  const files = Array.from(e.target.files ?? []);
                  e.target.value = '';
                  if (files.length > 0) take(files);
                }}
              />
            )}
            <div className="question-field">
              <textarea
                ref={area}
                id="questionInput"
                data-draft-kept
                data-voice-writes="message"
                className="question-textarea"
                value={text}
                rows={1}
                // 안내 글이 placeholder 대신 겹쳐 그려지는 동안 placeholder 는 한 칸 띄어쓰기다 — CSS 가 :placeholder-shown 으로 입력이
                // 비었는지만 읽는다.
                placeholder={guideShown ? ' ' : props.room ? props.room.hint : empty ? emptyHint : t('chat.input.placeholderFollowUp')}
                aria-label={t('session.message.label')}
                onChange={(e) => { setText(e.target.value, e.target.selectionStart); setCaret(e.target.selectionStart); setOpen(true); setPick(0); }}
                onSelect={(e) => setCaret(e.currentTarget.selectionStart)}
                onKeyDown={onKeyDown}
                onPaste={onPaste}
                onBlur={() => setOpen(false)}
              />
              {guideShown && (
                <>
                  <div id="starterQuestionGuide" className="question-guide" aria-hidden="true" data-testid="starter-guide">
                    {questions.map((question, i) => (
                      <div key={`${i}:${question}`}
                        className={cx('question-guide__line', i === current && 'is-current', i === leaving && 'is-leaving')}>
                        {question}
                      </div>
                    ))}
                  </div>
                  <kbd className="question-guide__tab" aria-hidden="true">Tab</kbd>
                </>
              )}
            </div>
            {props.chip}
            {members.length > 0 && (
              <Button variant="ghost" size="sm" className="question-mention-btn" onMouseDown={(e) => e.preventDefault()} onClick={startMention}>
                {t('mention.button')}
              </Button>
            )}
            <button
              ref={props.submitRef}
              type="button"
              id="questionSubmitBtn"
              className={cx('question-submit-btn', stopMode && 'stop-mode')}
              title={submitLabel ?? t('chat.input.send')}
              data-mode={stopping ? 'stopping' : stopMode ? 'stop' : running ? 'steer' : undefined}
              data-testid={stopMode ? 'stop-workflow' : 'send'}
              disabled={stopping || (!stopMode && (!writing || uploading.length > 0))}
              onClick={stopMode ? onStop : () => submit()}
            >
              <span className="submit-btn-text">
                {submitLabel ?? t('chat.input.ask')}
              </span>
              {/* 넓은 화면은 엔터 표시, 폰은 화살표 — CSS 가 폭으로 고른다. 엔터 표시는 "Enter 로 보낸다" 를 같이 말한다. */}
              <svg className="submit-btn-enter" viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="2"
                strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><polyline points="9 10 4 15 9 20" /><path d="M20 4v7a4 4 0 0 1-4 4H4" /></svg>
              <svg className="submit-btn-arrow" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="2.4"
                strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d="M12 19V5" /><path d="M5 12l7-7 7 7" /></svg>
            </button>
          </div>
          {props.status}
          <Footnote words={words} blank={props.room !== undefined} />
        </div>
      </div>
    </div>
  );
}

/**
 * The line under the input about answers. The talk of people (`blank`) keeps the room the same words take, unseen, so the input
 * stands at one height in both; so does a conversation whose words are not known yet.
 */
function Footnote({ words, blank }: { words?: ScreenWords; blank: boolean }) {
  const own = words !== undefined && !words.ready ? undefined : words?.footnote ?? t('chat.input.footnote');
  useEffect(() => { if (!blank && own !== undefined) footnoteBefore.text = own; }, [blank, own]);
  const text = blank ? footnoteBefore.text ?? own : own ?? footnoteBefore.text;
  return <p className="question-footnote" data-blank={blank || own === undefined || undefined}>{text}</p>;
}

interface AddItem {
  id: string;
  label: string;
  run: () => void;
}

/**
 * The small menu at the input's left end. With one item the button is that item — a one-item menu is not made to be
 * pressed twice. It opens upward: the input is at the bottom or the middle, so there is no room below.
 */
function ComposerAdd({ items }: { items: AddItem[] }) {
  const root = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);
  const only = items.length === 1 ? items[0] : null;

  useEffect(() => {
    if (!open) return;
    menu.current?.querySelector<HTMLElement>('[role="menuitem"]')?.focus();
    const outside = (e: MouseEvent) => { if (!root.current?.contains(e.target as Node)) setOpen(false); };
    document.addEventListener('click', outside);
    return () => document.removeEventListener('click', outside);
  }, [open]);

  function onMenuKey(e: KeyboardEvent<HTMLDivElement>) {
    const list = [...(menu.current?.querySelectorAll<HTMLElement>('[role="menuitem"]') ?? [])];
    const at = list.indexOf(document.activeElement as HTMLElement);
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault();
      list[(at + (e.key === 'ArrowDown' ? 1 : -1) + list.length) % list.length]?.focus();
    } else if (e.key === 'Escape') {
      e.preventDefault();
      e.stopPropagation();
      setOpen(false);
      button.current?.focus();
    } else if (e.key === 'Tab') {
      setOpen(false);
    }
  }

  const label = only ? only.label : items.map((item) => item.label).join(' · ');
  return (
    <div className="composer-add" ref={root}>
      <button ref={button} type="button" id="questionAddBtn" className="question-attach-btn" title={label} aria-label={label}
        aria-haspopup={only ? undefined : 'menu'} aria-expanded={only ? undefined : open} aria-controls={only ? undefined : 'questionAddMenu'}
        onClick={() => (only ? only.run() : setOpen((o) => !o))}
        onKeyDown={(e) => {
          if (only || (e.key !== 'ArrowUp' && e.key !== 'ArrowDown')) return;
          e.preventDefault();
          setOpen(true);
        }}>
        <svg width="18" height="18" fill="none" stroke="currentColor" viewBox="0 0 24 24" strokeWidth="2" strokeLinecap="round"
          strokeLinejoin="round" aria-hidden="true">
          <path d="M21.44 11.05l-9.19 9.19a6 6 0 01-8.49-8.49l9.19-9.19a4 4 0 015.66 5.66l-9.2 9.19a2 2 0 01-2.83-2.83l8.49-8.48" />
        </svg>
      </button>
      {!only && (
        <div ref={menu} className="ctx-menu composer-add__menu" id="questionAddMenu" role="menu" hidden={!open} onKeyDown={onMenuKey}>
          {items.map((item) => (
            <button key={item.id} type="button" className="ctx-menu-item" role="menuitem" id={item.id}
              onClick={() => { setOpen(false); item.run(); }}>
              <span className="ctx-menu-item-body"><span>{item.label}</span></span>
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
