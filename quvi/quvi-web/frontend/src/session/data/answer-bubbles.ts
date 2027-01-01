// 한 답이 서로 다른 말에 대한 답을 담으면 에이전트가 그 사이에 이 표시를 쓴다. quring-agent AnswerBubbles 와 같은 규칙 — 둘은 함께 바꾼다.
export const BUBBLE_MARK = '[[new_bubble]]';

const FENCE = /^\s*(`{3,}|~{3,})(.*)$/;
const DECORATION = /[\s`*_]/g;

const insideCode = (before: string) => (before.split('`').length - 1) % 2 === 1;

/** 표시가 아닌 줄이면 그 줄 하나, 표시가 든 줄이면 그 자리에서 나뉜 조각들. 문장 속의 `코드` 는 글이다. */
function cutLine(line: string): string[] {
  if (!line.includes(BUBBLE_MARK)) return [line];
  if (line.replace(DECORATION, '') === BUBBLE_MARK.replace(DECORATION, '')) return ['', ''];
  const out: string[] = [];
  let from = 0;
  for (let at = line.indexOf(BUBBLE_MARK); at >= 0; at = line.indexOf(BUBBLE_MARK, at + BUBBLE_MARK.length)) {
    if (insideCode(line.slice(0, at))) continue;
    out.push(line.slice(from, at));
    from = at + BUBBLE_MARK.length;
  }
  return [...out, line.slice(from)];
}

// 오는 중인 마지막 줄의 끝에 반쯤 쓰인 표시 — `[`·`**`·`**[[new_b`.
function withoutOpenMark(line: string): string {
  if (line.replace(DECORATION, '') === '') return '';
  for (let n = Math.min(line.length, BUBBLE_MARK.length - 1); n > 0; n--) {
    const rest = line.slice(0, line.length - n);
    if (!BUBBLE_MARK.startsWith(line.slice(line.length - n))) continue;
    if (rest.replace(DECORATION, '') === '') return '';
    return insideCode(rest) ? line : rest;
  }
  return line;
}

/**
 * 답 글을 말풍선마다의 글로 — 빈 말풍선은 없고, 표시가 없으면 받은 글 그대로 하나다. 코드 블록 안의 표시는 글이다.
 *
 * @param open 글이 아직 오는 중 — 끝에 반쯤 쓰인 표시는 보이지 않는다
 */
export function bubblesOf(text: string, open = false): string[] {
  if (!open && !text.includes(BUBBLE_MARK)) return [text];
  const bubbles: string[][] = [[]];
  let fence: string | null = null;
  const lines = text.split('\n');
  lines.forEach((line, i) => {
    const mark = FENCE.exec(line);
    const inCode = fence !== null || mark !== null;
    if (fence === null) fence = mark?.[1] ?? null;
    else if (mark !== null && mark[1].startsWith(fence) && mark[2].trim() === '') fence = null;
    const [first, ...more] = inCode ? [line] : cutLine(open && i === lines.length - 1 ? withoutOpenMark(line) : line);
    bubbles[bubbles.length - 1].push(first);
    more.forEach((part) => bubbles.push([part]));
  });
  if (bubbles.length === 1) return [bubbles[0].join('\n')];
  const said = bubbles.map((part) => part.join('\n').replace(/^(?:[ \t]*\n)+/, '').trimEnd()).filter((part) => part.trim() !== '');
  return said.length === 0 ? [''] : said;
}
