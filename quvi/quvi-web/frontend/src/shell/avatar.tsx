const TONES = 6;

/** 이름이 같으면 어디서나 같은 색 — id 로 정한다. 색은 토큰의 avatar 칸 중 하나다. */
export function toneOf(id: string): number {
  let h = 0;
  for (const c of id) h = (h * 31 + c.charCodeAt(0)) % 9973;
  return (h % TONES) + 1;
}

export function initialOf(name: string | undefined): string {
  return [...(name ?? '?').trim()][0]?.toUpperCase() ?? '?';
}

interface Props {
  id: string;
  name?: string;
  kind?: 'person' | 'agent';
  /** `md` 는 줄이 두 층인 목록의 것이다. */
  size?: 'sm' | 'md' | 'lg';
  title?: string;
}

/** 사람은 동그라미, 에이전트는 둥근 네모 — 얼굴만 보고도 누가 사람인지 안다. */
export function Avatar({ id, name, kind = 'person', size, title }: Props) {
  return (
    <span
      className={size ? `avatar avatar--${size}` : 'avatar'}
      data-kind={kind}
      data-tone={toneOf(id)}
      title={title ?? name}
      aria-hidden={title === undefined}
    >
      {initialOf(name)}
    </span>
  );
}
