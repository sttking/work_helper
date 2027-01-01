import type { ReactNode } from 'react';

/** One part's specimen block. `name` is the part's CSS file name; `?part=<name>` shows only that block. */
export function Section({ name, children }: { name: string; children: ReactNode }) {
  const only = new URLSearchParams(window.location.search).get('part');
  if (only !== null && only !== name) return null;
  return (
    <section className="gallery-section" data-part={name}>
      <h2 className="gallery-title">{name}</h2>
      <div className="gallery-body">{children}</div>
    </section>
  );
}
