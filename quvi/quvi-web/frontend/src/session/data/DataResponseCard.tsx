// web_quvi chat-js/chat/data-response-card.js 의 `dataResponseCard` — QUVI 가 결과의 전 행에서 숫자를 채운 문장이다.
// 숫자는 모델이 옮겨 적은 것이 아니라 QUVI 가 채운 값이라, 값마다 표시를 달고 그 위에 올리면 어느 식이 어느 결과에서 셌는지 보인다.
// 아래 글(모델의 해석)과 숫자가 어긋나면 이 카드가 맞다.
import { useLayoutEffect, useMemo, useRef } from 'react';
import { t } from '../../i18n';
import { useMarkdownReady } from '../answer/AnswerText';
import type { DataResponseEntry } from '../types';
import { tn } from './breakdown';
import { dataResponseHtml } from './data-response';

export function DataResponseCard({ data }: { data: DataResponseEntry }) {
  const ready = useMarkdownReady();
  // ready 는 renderMarkdown 이 전역 marked 를 읽으므로 다시 그리는 신호로만 쓴다.
  const html = useMemo(() => dataResponseHtml(data), [data, ready]);
  const text = useRef<HTMLDivElement>(null);
  // table1·table2 는 식을 채우려고 QUVI 가 붙인 이름이라 사용자에게 보이지 않는다 — 행 수만 보인다.
  const rows = (Array.isArray(data.tables) ? data.tables : []).map((table) => tn('chat_conversation.messageResult.rows', table.rowCount ?? 0)).join(' · ');

  // 문장 끝에 붙는다 — 끝이 표나 목록이면 그 아래 줄에 선다. 글의 innerHTML 은 html 이 바뀔 때만 다시 들어가므로 그때마다 다시 단다.
  useLayoutEffect(() => {
    const box = text.current;
    if (box === null || rows === '') return;
    const last = box.lastElementChild;
    const icon = infoIcon(rows);
    (last && last.tagName === 'P' ? last : box).appendChild(icon);
    return () => icon.remove();
  }, [html, rows]);

  return (
    <div className="data-response-card" data-testid={`data-response-${data.id}`}>
      <div ref={text} className="data-response-card__text message-markdown" dangerouslySetInnerHTML={{ __html: html }} />
    </div>
  );
}

let infoSeq = 0;

// 카드마다 같은 문구가 붙으면 난잡해서 문장 끝 ⓘ 에 접었다 — 올리거나(hover)·Tab 으로 가거나·탭하면(is-open) 뜬다.
function infoIcon(rows: string): HTMLElement {
  const id = `data-response-info-${++infoSeq}`;
  const wrap = document.createElement('span');
  wrap.className = 'data-response-card__info';

  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'data-response-card__info-btn';
  button.textContent = 'i';
  button.setAttribute('aria-label', t('chat_conversation.dataResponse.infoLabel'));
  button.setAttribute('aria-describedby', id);
  button.addEventListener('click', () => wrap.classList.toggle('is-open'));
  button.addEventListener('blur', () => wrap.classList.remove('is-open'));

  const tip = document.createElement('span');
  tip.className = 'data-response-card__info-tip';
  tip.id = id;
  tip.setAttribute('role', 'tooltip');
  const filled = document.createElement('b');
  filled.textContent = t('chat_conversation.dataResponse.filled');
  const count = document.createElement('span');
  count.className = 'data-response-card__info-rows';
  count.textContent = rows;
  tip.append(filled, count);

  wrap.append(button, tip);
  return wrap;
}
