import { ICONS } from '@vendor/chat-js/chat/icons.js';
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { t } from '../../i18n';
import '@vendor/chat-css/vendor/github-dark.min.css';
import './answer.css';
import { chartConfigOf } from './chart';
import { withoutConsentLinks } from '../connect/consent';
import { renderMarkdown } from './markdown-renderer';
import { mermaidOutsideReason } from './mermaid';
import { loadChart, loadMarkdown, loadMermaid, type ChartConstructor, type ChartInstance } from './vendor';

let markdownReady = false;

/** 답 글을 그리는 라이브러리가 섰는가 — 서기 전에 그린 글은 글자로 보이고, 선 뒤에 다시 그린다. */
export function useMarkdownReady(): boolean {
  const [ready, setReady] = useState(markdownReady);
  useEffect(() => {
    if (ready) return;
    let alive = true;
    loadMarkdown().then(() => {
      markdownReady = true;
      if (alive) setReady(true);
    }, (e) => console.warn('markdown libraries unavailable — the answer stays as text:', e));
    return () => { alive = false; };
  }, [ready]);
  return ready;
}

/**
 * 에이전트의 답 글 — web_quvi 채팅에서 옮긴 renderer(`markdown-renderer.ts`, 안전 설정 `@vendor/shared-js/markdown.js`)로 그린다.
 * `settled` 가 false 인 동안(흐르는 답)은 글만 그리고, 차트·다이어그램은 답이 끝난 뒤 그린다 — 반쯤 온 원문은 그림이 아니다.
 *
 * @param pictures false 면 글이 가리키는 그림을 부르지 않고 그 이름만 쓴다 — 남이 쓴 파일이 보는 사람의 브라우저로 무엇을 부르지 못하게
 * @param connect 계정 연결 주소를 글 아래의 카드(connect/ConnectCard.tsx)가 대신한다 — 카드를 세우는 쪽만 켠다
 */
export function AnswerText({ text, settled, pictures = true, connect = false }: {
  text: string; settled: boolean; pictures?: boolean; connect?: boolean;
}) {
  const ready = useMarkdownReady();

  // ready 는 renderMarkdown 이 전역 marked 를 읽으므로 다시 그리는 신호로만 쓴다.
  const html = useMemo(() => renderMarkdown(text, (drawn) => {
    const said = connect && settled ? withoutConsentLinks(drawn, t('connect.below')) : drawn;
    return pictures ? said : namePictures(said);
  }), [text, pictures, connect, settled, ready]);
  const box = useRef<HTMLDivElement>(null);

  // innerHTML 은 html 이 바뀔 때만 React 가 다시 넣는다 — 그때마다 코드 상자를 새로 짠다.
  useLayoutEffect(() => {
    if (box.current) frameCodeBlocks(box.current);
  }, [html]);

  useEffect(() => {
    const el = box.current;
    if (!settled || el === null) return;
    const charts: ChartInstance[] = [];
    let alive = true;
    drawCharts(el, charts, () => alive);
    drawMermaid(el, () => alive);
    return () => {
      alive = false;
      charts.forEach((c) => c.destroy());
    };
  }, [html, settled]);

  return <div ref={box} className="message-markdown" data-testid="answer" dangerouslySetInnerHTML={{ __html: html }} />;
}

// template 안의 그림은 불리지 않는다.
function namePictures(html: string): string {
  if (!html.includes('<img')) return html;
  const box = document.createElement('template');
  box.innerHTML = html;
  box.content.querySelectorAll('img').forEach((img) => img.replaceWith(img.alt));
  return box.innerHTML;
}

// 코드 블록마다 [언어 · 복사] 머리줄을 상자 안 위에 단다 — web_quvi 채팅의 `frameCodeBlocks`(response-display.js)와 같은 모양.
// 차트·mermaid 블록도 같은 상자다: 그림으로 바뀐 뒤에도 원문을 복사한다.
function frameCodeBlocks(el: HTMLElement) {
  el.querySelectorAll('pre').forEach((pre) => {
    if (pre.parentElement?.classList.contains('message-codeblock')) return;
    const code = pre.querySelector('code');
    const lang = code && /(?:^|\s)language-(\S+)/.exec(code.className);
    const frame = document.createElement('div');
    frame.className = 'message-codeblock';
    const bar = document.createElement('div');
    bar.className = 'message-codeblock__bar';
    const name = document.createElement('span');
    name.className = 'message-codeblock__lang';
    name.textContent = lang ? lang[1] : '';
    bar.append(name, copyButton(() => (code ?? pre).textContent?.replace(/\n$/, '') ?? ''));
    pre.replaceWith(frame);
    frame.append(bar, pre);
  });
}

function copyButton(textOf: () => string): HTMLButtonElement {
  const btn = document.createElement('button');
  btn.type = 'button';
  btn.className = 'message-codeblock__copy';
  let timer: ReturnType<typeof setTimeout> | undefined;
  const paint = (copied: boolean) => {
    const label = t(copied ? 'answer.copied' : 'answer.copyCode');
    btn.innerHTML = copied ? ICONS.check : ICONS.copy;
    btn.title = label;
    btn.setAttribute('aria-label', label);
    btn.classList.toggle('is-copied', copied);
  };
  paint(false);
  btn.addEventListener('click', () => {
    copyText(textOf()).then(() => {
      paint(true);
      clearTimeout(timer);
      timer = setTimeout(() => paint(false), 1500);
    }, (e) => console.error('Clipboard copy failed:', e));
  });
  return btn;
}

// HTTPS 가 아니면 navigator.clipboard 가 없다 — execCommand 로 떨어진다.
function copyText(text: string): Promise<void> {
  if (navigator.clipboard?.writeText) return navigator.clipboard.writeText(text);
  const area = document.createElement('textarea');
  area.value = text;
  area.style.position = 'fixed';
  area.style.opacity = '0';
  document.body.appendChild(area);
  area.select();
  const ok = document.execCommand('copy');
  area.remove();
  return ok ? Promise.resolve() : Promise.reject(new Error('execCommand copy failed'));
}

function drawCharts(el: HTMLElement, charts: ChartInstance[], alive: () => boolean) {
  const blocks = [...el.querySelectorAll('pre > code.language-chart')];
  if (blocks.length === 0) return;
  loadChart().then((Chart) => {
    if (!alive()) return;
    applyTheme(Chart);
    for (const code of blocks) {
      const pre = code.parentElement as HTMLElement;
      const parsed = chartConfigOf(code.textContent ?? '');
      if (typeof parsed === 'string') {
        failNote(pre, t('answer.chartFailed', { reason: parsed }));
        continue;
      }
      const figure = document.createElement('div');
      figure.className = 'message-chart';
      const canvas = document.createElement('canvas');
      figure.append(canvas);
      pre.hidden = true;
      pre.after(figure);
      try {
        charts.push(new Chart(canvas, { ...parsed, options: { responsive: true, maintainAspectRatio: false, ...parsed.options } }));
      } catch (e) {
        figure.remove();
        pre.hidden = false;
        failNote(pre, t('answer.chartFailed', { reason: String((e as Error)?.message ?? e).split('\n')[0] }));
      }
    }
  }, (e) => console.warn('Chart.js unavailable — leaving the chart block as code:', e));
}

// Alert 부품(tone failure, compact)의 markup — 답 글은 innerHTML 이라 React 부품을 꽂지 못해 같은 class 로 낸다.
function failNote(pre: HTMLElement, text: string) {
  const note = document.createElement('div');
  note.className = 'alert alert--failure alert--compact';
  note.setAttribute('role', 'alert');
  const message = document.createElement('div');
  message.className = 'alert__message';
  message.textContent = text;
  const icon = document.createElement('span');
  icon.className = 'alert__icon';
  icon.setAttribute('aria-hidden', 'true');
  icon.innerHTML = ICONS.markAlert;
  note.append(icon, message);
  pre.after(note);
}

const OUTSIDE_TEXT = {
  config: 'answer.mermaid.outside.config',
  imageShape: 'answer.mermaid.outside.imageShape',
  html: 'answer.mermaid.outside.html',
  css: 'answer.mermaid.outside.css',
} as const;

let mermaidSeq = 0;

// securityLevel 'strict' — 글은 인코딩되고 클릭 핸들러가 없으며, 그리는 재료는 펜스 안 텍스트뿐이다. 밖을 부르는 블록은
// render 에 넘기지 않는다(mermaid.ts). 못 그리면 코드 상자 그대로 두고 아래에 까닭 한 줄.
function drawMermaid(el: HTMLElement, alive: () => boolean) {
  const blocks = [...el.querySelectorAll('pre > code.language-mermaid')];
  if (blocks.length === 0) return;
  loadMermaid().then((mermaid) => {
    if (!alive()) return;
    mermaid.initialize({
      startOnLoad: false,
      securityLevel: 'strict',
      suppressErrorRendering: true,
      theme: document.documentElement.dataset.theme === 'dark' ? 'dark' : 'default',
    });
    for (const code of blocks) {
      const pre = code.parentElement as HTMLElement;
      const source = code.textContent ?? '';
      const outside = mermaidOutsideReason(source);
      if (outside !== null) {
        failNote(pre, t('answer.mermaid.failed', { reason: t(OUTSIDE_TEXT[outside]) }));
        continue;
      }
      mermaid.render(`answer-mermaid-${++mermaidSeq}`, source).then((out) => {
        if (!alive() || !pre.isConnected) return;
        const figure = document.createElement('div');
        figure.className = 'message-mermaid';
        figure.innerHTML = out.svg;
        pre.hidden = true;
        pre.after(figure);
      }, (e: unknown) => failNote(pre, t('answer.mermaid.failed', { reason: String((e as Error)?.message ?? e).split('\n')[0] })));
    }
  }, (e) => console.warn('mermaid unavailable — leaving the code block as is:', e));
}

// 축·범례 글자와 격자선은 화면 토큰의 색을 읽는다 — 어두운 테마에서 Chart.js 기본 회색이 묻히지 않게. 테마는 바뀔 수 있어 그릴 때마다 읽는다.
function applyTheme(Chart: ChartConstructor) {
  const css = getComputedStyle(document.documentElement);
  const text = css.getPropertyValue('--text-secondary').trim();
  const line = css.getPropertyValue('--border-line').trim();
  const font = css.getPropertyValue('--font-body').trim();
  if (text) Chart.defaults.color = text;
  // trap: defaults.borderColor 를 바꾸면 Chart.js 의 자동 색(Colors plugin)이 꺼져 막대가 회색이 된다 — 축의 선만 바꾼다.
  if (line) {
    Chart.defaults.scale.grid.color = line;
    Chart.defaults.scale.border.color = line;
  }
  if (font) Chart.defaults.font.family = font;
}
