// ```mermaid 블록의 거절 규칙 — web_quvi 콘솔 대화 화면(quvibot-renderer.js)의 규칙을 옮긴 것(#9197).
//
// 그리는 동안 브라우저가 다른 서버를 부르게 되는 블록은 그리지 않는다 — 답이 그린 그림이 스스로 밖을 부르지 않아야 한다.
// mermaid 는 이미지 모양(A@{ img: … })의 주소를 배치하며 new Image() 로 부르고, 설정(%%{…}%% · frontmatter)과 style·classDef 의
// CSS 를 거르지 않고 SVG 의 <style> 에 넣는다 — securityLevel 'strict' 는 어느 것도 막지 않는다. 부르는 일이 render 도중에
// 일어나므로 그린 뒤 SVG 를 고치는 것으로는 늦다. trap: CSS 는 mermaid 표기(#40; → '(')와 CSS 이스케이프(\72 → 'r')로
// url( 을 감출 수 있어, 둘을 풀어 본 글에서도 찾는다.
// 라벨의 HTML 도 같다 — strict 는 라벨을 DOMPurify 기본값으로만 걸러 <img src>·<image href>·<video poster> 가 남고,
// htmlLabels 기본값(true)이라 그대로 그려진다. HTML 표기는 원문에서만 찾는다: mermaid 표기(#60;)는 그린 SVG 에서
// 글자로 남아 태그가 되지 않는다.
// 막을 때는 걸린 까닭 하나만 말한다 — 무엇을 빼면 그려지는지 알게.
const MERMAID_DIRECTIVE = /%%\s*\{/;
const MERMAID_FRONTMATTER = /^\s*---/;
const MERMAID_IMAGE_SHAPE = /@\{[\s\S]*(?:\bimg\b|\\)/;
const MERMAID_CSS_FETCH = /url\(|image-set\(|@import/i;
const MERMAID_HTML_FETCH = /<(?:img|image|feimage|picture|source|video|audio|track|input|object|embed|iframe|frame|link|svg|math)\b|<[a-z][^>]*[\s/](?:src|srcset|poster|background|data)\s*=/i;

// frontmatter 의 위쪽 키 셋 가운데 config 만 설정이 된다 — title·displayMode 는 글자로만 쓰인다. config 는 키를 골라
// 받지 않는다: YAML 이스케이프(url()가 url( 을 감춰도 아래 CSS 검사는 그 표기를 풀지 않는다.
// trap: mermaid 는 첫 줄과 같은 들여쓰기의 '---' 줄에서 frontmatter 를 닫는다. 닫는 줄을 그보다 느슨하게 찾으면 mermaid 가
// 아직 YAML 로 읽는 줄(config: …)을 다이어그램으로 보고 지나친다 — 닫는 줄이 없으면 막는다.
// 여는 줄 뒤 빈 줄만 지난 '---'(---\n---, ---\n\n---)도 mermaid 는 닫는 줄로 보지 않고 다음 '---' 까지 YAML 로 읽는다 — 막는다.
const MERMAID_FRONTMATTER_TEXT_LINE = /^(?:(?:title|displayMode)[ \t]*:(?:[ \t]+[^\s[{&*!|>][^\n]*)?|[ \t]*(?:#.*)?)$/;

function frontmatterOnlyText(text: string): boolean {
  const lines = text.replace(/\r\n?/g, '\n').split('\n');
  const open = /^([ \t]*)---[ \t]*$/.exec(lines[0]);
  if (!open) return false;
  const indent = open[1];
  let body = false;
  for (let i = 1; i < lines.length - 1; i++) {
    const line = lines[i];
    if (line.replace(/[ \t]+$/, '') === indent + '---') return body;
    if (!MERMAID_FRONTMATTER_TEXT_LINE.test(line.indexOf(indent) === 0 ? line.slice(indent.length) : line)) return false;
    if (/\S/.test(line)) body = true;
  }
  return false;
}

export type OutsideReason = 'config' | 'imageShape' | 'html' | 'css';

/** 그리면 다른 서버를 부르게 되는 까닭 하나, 없으면 null. */
export function mermaidOutsideReason(text: string): OutsideReason | null {
  if (MERMAID_DIRECTIVE.test(text) || (MERMAID_FRONTMATTER.test(text) && !frontmatterOnlyText(text))) return 'config';
  if (MERMAID_IMAGE_SHAPE.test(text)) return 'imageShape';
  if (MERMAID_HTML_FETCH.test(text)) return 'html';
  const css = text
    .replace(/#(\d+);/g, (_m, n: string) => String.fromCharCode(Number(n) % 65536))
    .replace(/#lpar;/gi, '(').replace(/#commat;/gi, '@').replace(/#bsol;/gi, '\\')
    .replace(/\\([0-9a-fA-F]{1,6})\s?/g, (_m, h: string) => String.fromCharCode(parseInt(h, 16) % 65536))
    .replace(/\\([\s\S])/g, '$1');
  return MERMAID_CSS_FETCH.test(text) || MERMAID_CSS_FETCH.test(css) ? 'css' : null;
}
