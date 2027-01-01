// ```chart 블록 — 에이전트가 Chart.js 설정을 JSON 으로 적는다(quring-agent 의 기본 프롬프트). JSON 이라 함수·코드가 실리지 않는다.
const TYPES = new Set(['bar', 'line', 'pie', 'doughnut', 'radar', 'polarArea', 'scatter', 'bubble']);

export interface ChartConfig {
  type: string;
  data: { labels?: unknown[]; datasets: unknown[] };
  options: Record<string, unknown>;
}

/** 그릴 수 있는 설정이면 그 설정(type·data·options 만), 아니면 왜 못 그리는지 한 줄. `plugins` 같은 다른 키는 버린다. */
export function chartConfigOf(source: string): ChartConfig | string {
  let raw: unknown;
  try {
    raw = JSON.parse(source);
  } catch (e) {
    return (e as Error).message;
  }
  if (!isObject(raw)) return 'not a JSON object';
  if (typeof raw.type !== 'string' || !TYPES.has(raw.type)) return `unsupported chart type: ${String(raw.type)}`;
  const data = raw.data;
  if (!isObject(data) || !Array.isArray(data.datasets) || data.datasets.length === 0) return 'data.datasets is empty';
  if (data.labels !== undefined && !Array.isArray(data.labels)) return 'data.labels is not a list';
  return {
    type: raw.type,
    data: { labels: data.labels as unknown[] | undefined, datasets: data.datasets },
    options: isObject(raw.options) ? raw.options : {},
  };
}

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v);
}
