import { describe, expect, it } from 'vitest';
import { chartConfigOf } from './chart';

// invariant: 답의 차트 블록에서 Chart.js 로 넘어가는 것은 type·data·options 셋뿐이고, 그릴 수 없는 블록은 까닭 한 줄로 남는다.
describe('chartConfigOf', () => {
  it('keeps only type, data and options', () => {
    const got = chartConfigOf(JSON.stringify({
      type: 'bar',
      data: { labels: ['A'], datasets: [{ label: 'x', data: [1] }] },
      plugins: [{ id: 'p' }],
    }));
    expect(got).toEqual({ type: 'bar', data: { labels: ['A'], datasets: [{ label: 'x', data: [1] }] }, options: {} });
  });

  it.each([
    ['{"type": "bar"', 'not JSON'],
    ['[1, 2]', 'not an object'],
    ['{"type": "funnel", "data": {"datasets": [{}]}}', 'an unknown type'],
    ['{"type": "line", "data": {"datasets": []}}', 'no datasets'],
  ])('refuses %s (%s) with a reason', (source) => {
    expect(typeof chartConfigOf(source)).toBe('string');
  });
});
