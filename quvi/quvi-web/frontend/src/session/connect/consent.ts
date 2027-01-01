import { renderMarkdown } from '../answer/markdown-renderer';

/**
 * 답 글 속의 계정 연결 주소 — 이 화면이 열린 바로 그 서버의 것만이다. 표의 본문은 서명될 뿐 가려지지 않아 화면이 읽을 수 있다
 * (quring-agent McpOAuthService#consentUrl). 읽은 것으로 여는 것은 없고, 여는 판정은 서버가 한다.
 */
export interface ConsentLink {
  href: string;
  /** 사람과 서버를 가리키는 값 — 그 사람의 연결 목록에서 같은 값을 찾는다. */
  ref: string;
  /** 글이 말한 서버의 이름, 없으면 서버 주소의 호스트. */
  server: string;
  issuedAt: number;
  expiresAt: number;
}

const PATH = '/api/mcp-oauth/authorize';

function bodyOf(ticket: string): Record<string, unknown> | null {
  const parts = ticket.split('.');
  if (parts.length !== 3 || parts[2] === '') return null;
  try {
    const bytes = Uint8Array.from(atob(parts[1].replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0));
    const body: unknown = JSON.parse(new TextDecoder().decode(bytes));
    return typeof body === 'object' && body !== null ? body as Record<string, unknown> : null;
  } catch {
    return null;
  }
}

/** 카드가 설 주소면 그 내용. `c` 가 없는 표는 카드가 생기기 전의 것이라 누구의 것인지 알 수 없다 — 글 그대로 둔다. */
export function consentLinkOf(address: string, named?: string): ConsentLink | null {
  let url: URL;
  try {
    url = new URL(address);
  } catch {
    return null;
  }
  if (url.origin !== window.location.origin || url.pathname !== PATH || url.username !== '' || url.password !== '') return null;
  const body = bodyOf(url.searchParams.get('ticket') ?? '');
  if (body === null || typeof body.c !== 'string' || typeof body.s !== 'string'
    || typeof body.iat !== 'number' || typeof body.exp !== 'number') return null;
  let host = body.s;
  try {
    host = new URL(body.s).host || body.s;
  } catch {
    // 주소로 읽히지 않으면 적힌 그대로가 이름이다.
  }
  return { href: address, ref: body.c, server: named ?? host, issuedAt: body.iat * 1000, expiresAt: body.exp * 1000 };
}

// quring-agent resources/words/<언어>.json 의 oauth.connectFirst — 말마다 한 줄. 여기 없는 말의 문장은 카드 없이 글로 보인다.
const SENTENCES = [
  String.raw`MCP \uB3C4\uAD6C '([^'\n]+)' \uC0AC\uC6A9\uC5D0\uB294 \uACC4\uC815 \uC5F0\uACB0\uC774 \uD544\uC694\uD569\uB2C8\uB2E4\. \uB2E4\uC74C \uB9C1\uD06C\uC5D0\uC11C \uC778\uC99D\uD558\uC138\uC694:`,
  String.raw`Using the MCP tool '([^'\n]+)' needs your account to be connected\. Sign in at this link:`,
].map((said) => new RegExp(`${said} (https?:\\/\\/[^\\s<>"'\`]+)`, 'g'));

export interface ConsentSplit { text: string; links: ConsentLink[] }

// 한 서버에 카드 하나 — 같은 서버의 주소가 둘이면 나중 것이 아직 열린다.
function oneEach(links: ConsentLink[]): ConsentLink[] {
  return [...new Map(links.map((l) => [l.ref, l])).values()];
}

/** 서버가 쓴 연결 안내 문장을 카드로 덜어 낸 글 — 카드가 같은 말을 한다. 그 밖의 글은 그대로다. */
export function splitNotice(text: string): ConsentSplit {
  if (!text.includes(PATH)) return { text, links: [] };
  const links: ConsentLink[] = [];
  const rest = SENTENCES.reduce((left, sentence) => left.replace(sentence, (whole, name: string, address: string) => {
    const link = consentLinkOf(address, name);
    if (link === null) return whole;
    links.push(link);
    return '';
  }), text);
  return links.length === 0 ? { text, links } : { text: rest.replace(/\n{3,}/g, '\n\n').trim(), links: oneEach(links) };
}

const MEDIA = 'img, hr, input, pre';

/** {@link splitNotice} 에 더해 에이전트가 제 말로 적어 준 주소까지. 글 속의 그 자리는 {@link withoutConsentLinks} 가 바꾼다. */
export function splitAnswer(text: string): ConsentSplit {
  const notice = splitNotice(text);
  if (!notice.text.includes(PATH)) return notice;
  const html = renderMarkdown(notice.text);
  const drawn = document.createElement('template');
  drawn.innerHTML = html;
  const own = [...drawn.content.querySelectorAll('a[href]')].flatMap((a) => consentLinkOf(a.getAttribute('href') ?? '') ?? []);
  if (own.length === 0) return notice;
  const rest = document.createElement('template');
  rest.innerHTML = withoutConsentLinks(html, '');
  const nothingLeft = rest.content.textContent?.trim() === '' && rest.content.querySelector(MEDIA) === null;
  return { text: nothingLeft ? '' : notice.text, links: oneEach([...notice.links, ...own]) };
}

// 링크를 뺀 줄에 남은 것이 없거나 「flow:」 같은 이름표 하나뿐이다 — 카드의 제목이 그 말을 한다.
const ONLY_A_LABEL = /^\s*(?:\S{1,40}\s*[:\uFF1A])?\s*$/;

/** 그린 답에서 카드가 대신하는 링크를 걷는다 — 링크뿐인 줄은 줄째로, 문장 속의 것은 그 이름이나 `below` 로 남는다. */
export function withoutConsentLinks(html: string, below: string): string {
  if (!html.includes(PATH)) return html;
  const box = document.createElement('template');
  box.innerHTML = html;
  box.content.querySelectorAll('a[href]').forEach((a) => {
    if (consentLinkOf(a.getAttribute('href') ?? '') === null) return;
    const label = a.textContent ?? '';
    const line = a.closest('li, p');
    const place = document.createTextNode('');
    a.replaceWith(place);
    if (line !== null && ONLY_A_LABEL.test(line.textContent ?? '') && line.querySelector(`a, ${MEDIA}`) === null) {
      const list = line.parentElement;
      line.remove();
      if (list?.matches('ul, ol') && list.children.length === 0) list.remove();
      return;
    }
    place.data = label.includes(PATH) || label.trim() === '' ? below : label;
  });
  return box.innerHTML;
}
