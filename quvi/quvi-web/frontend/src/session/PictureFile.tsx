import { useEffect, useRef, useState, type ReactNode } from 'react';
import { AttachmentChip } from '../components/AttachmentChip';
import { mayBePicture, pictureOf } from './picture';
import { fileTitle } from './ResultFile';

interface Props {
  name: string;
  size?: number;
  /** 보는 사람의 권한으로 그 파일을 읽는다. `source` 가 같으면 같은 파일이다. */
  read: () => Promise<Response>;
  source: string;
  /** 오른쪽 판에서 크게 연다. */
  onOpen: () => void;
  testId?: string;
  /** As of `ResultFile`; `children` tell of their own. */
  at?: (el: Element | null) => void;
  /** 그림으로 그리지 못할 때 — 여느 파일의 모양. */
  children: ReactNode;
}

/** 그림 파일 하나 — 썸네일로 서고 누르면 오른쪽 판에서 크게 보인다. 읽을 수 없거나 그릴 수 없으면 `children`. */
export function PictureFile(props: Props) {
  return mayBePicture(props.name, props.size) ? <Picture key={`${props.source}:${props.size}`} {...props} /> : <>{props.children}</>;
}

// 화면에 들어오기 조금 전에 받는다.
const AHEAD = '400px';

function Picture({ name, size, read, onOpen, testId, at, children }: Props) {
  const [url, setUrl] = useState<string | null | undefined>(undefined);
  const spot = useRef<HTMLSpanElement>(null);
  const readNow = useRef(read);
  readNow.current = read;

  useEffect(() => {
    let live = true;
    let made: string | null = null;
    const load = async () => {
      const blob = await pictureOf(await readNow.current(), size).catch(() => null);
      if (!live) return;
      made = blob === null ? null : URL.createObjectURL(blob);
      setUrl(made);
    };
    const start = () => void load().catch(() => { if (live) setUrl(null); });
    let observer: IntersectionObserver | null = null;
    if (typeof IntersectionObserver === 'undefined' || spot.current === null) start();
    else {
      observer = new IntersectionObserver((seen) => {
        if (!seen.some((s) => s.isIntersecting)) return;
        observer?.disconnect();
        start();
      }, { rootMargin: AHEAD });
      observer.observe(spot.current);
    }
    return () => {
      live = false;
      observer?.disconnect();
      if (made !== null) URL.revokeObjectURL(made);
    };
  }, [size]);

  if (url === null) return <>{children}</>;
  const title = fileTitle(name);
  // Not read yet, it is a picture all the same for whoever looks for one (screen/find.ts); once read, its img is.
  const awaited = url === undefined ? { 'data-find-kind': 'picture', role: 'img', 'aria-label': title } : {};
  return (
    <span ref={(el) => { spot.current = el; at?.(el); }} className="picture-file" {...awaited}>
      <AttachmentChip kind="image" large name={title} size={size} thumbUrl={url} testId={testId} opens={name}
        onOpen={url === undefined ? undefined : onOpen} onThumbError={() => setUrl(null)} />
    </span>
  );
}
