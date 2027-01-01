// Purpose: invariant — a text in which something said is missing is never taken for all of it, and one that is only written more cleanly is.
import { describe, expect, it } from 'vitest';
import { holdsAll, withoutAsking } from './verbatim';

const said = '음 어제 창고에서 재고를 세어 보니 전산에는 천이백 개로 되어 있는데 실제로는 천백팔십 개밖에 없었습니다 '
  + '그래서 이번 주 금요일까지 차이가 난 이유를 찾아서 다시 알려 드리겠습니다 '
  + '혹시 다른 창고로 옮긴 기록이 있으면 저한테 먼저 보내 주세요';
const clean = '어제 창고에서 재고를 세어 보니 전산에는 1,200개로 되어 있는데 실제로는 1,180개밖에 없었습니다. '
  + '그래서 이번 주 금요일까지 차이가 난 이유를 찾아서 다시 알려 드리겠습니다. '
  + '혹시 다른 창고로 옮긴 기록이 있으면 저한테 먼저 보내 주세요.';

describe('holdsAll', () => {
  it('takes punctuation, figures in digits, a word heard otherwise and a filler left out', () => {
    expect(holdsAll(said, clean)).toBe(true);
    expect(holdsAll('금요일까지 이유를 찻아서 알려 드리겠습니다', '금요일까지 이유를 찾아서 알려 드리겠습니다.')).toBe(true);
    expect(holdsAll('Please send the MCP report by Friday', 'please send the mcp report by friday.')).toBe(true);
  });

  it.each([
    ['its beginning', clean.slice(clean.indexOf('그래서'))],
    ['a sentence in the middle', clean.replace(/그래서.*드리겠습니다\. /, '')],
    ['its end', clean.slice(0, clean.indexOf('혹시'))],
    ['the wording, summed up', '재고가 전산과 20개 차이 나서 금요일까지 원인을 찾겠습니다. 이동 기록이 있으면 보내 주세요.'],
  ])('does not take a text that lost %s', (_, text) => {
    expect(holdsAll(said, text)).toBe(false);
  });

  it('finds one lost sentence in ten minutes of talk', () => {
    const lines = Array.from({ length: 60 }, (_, i) => `${i}번째 항목은 담당자가 확인한 뒤에 다음 회의에서 정합니다.`);
    const whole = lines.join(' ');
    expect(holdsAll(whole, whole)).toBe(true);
    expect(holdsAll(whole, lines.filter((_, i) => i !== 31).join(' '))).toBe(false);
  });

  it('boundary: holds when nothing was heard, and is not sure of more than it compares', () => {
    expect(holdsAll(' . ', '글')).toBe(true);
    expect(holdsAll('가'.repeat(4_001), '가'.repeat(4_001))).toBe(false);
  });
});

describe('withoutAsking', () => {
  it('cuts the asking off at the beginning or the end', () => {
    expect(withoutAsking('음, 이렇게 적어줘. 내일 세 시에 만나요', '이렇게 적어 줘')).toBe('내일 세 시에 만나요');
    expect(withoutAsking('내일 세 시에 만나요 라고 적어 줘', '라고 적어줘')).toBe('내일 세 시에 만나요');
  });

  it('leaves alone what stands in the middle, was not said, or is too long to be only an asking', () => {
    const text = '오늘 회의에서 나온 말을 적어 줘 라고 부탁한 분이 있었습니다';
    for (const asking of ['적어 줘', '써 줘', text, '']) expect(withoutAsking(text, asking)).toBe(text);
  });
});
