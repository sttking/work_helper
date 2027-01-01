import type { CallToolResult } from './session';

/** One read the page made and what it got, for a file of the page that has nobody to ask (`page-file-call`, `ExportReportHtml`). */
export interface PageAnswer {
  name: string;
  arguments: Record<string, unknown>;
  result: CallToolResult;
}

const MAX_ANSWERS = 200;
// The request that carries them is held to 15 MB, the page itself included.
const MAX_CHARS = 8_000_000;

/** The answers a page has now: the last one of each call. What does not fit is dropped, the oldest first. */
export class PageAnswers {
  private readonly kept = new Map<string, { answer: PageAnswer; chars: number }>();
  private chars = 0;

  add(name: string, args: Record<string, unknown>, result: CallToolResult): void {
    if (result.isError) return;
    const key = `${name} ${JSON.stringify(args)}`;
    this.drop(key);
    const answer = { name, arguments: args, result };
    const chars = JSON.stringify(answer).length;
    this.kept.set(key, { answer, chars });
    this.chars += chars;
    for (const oldest of this.kept.keys()) {
      if (this.kept.size <= MAX_ANSWERS && this.chars <= MAX_CHARS) return;
      this.drop(oldest);
    }
  }

  all(): PageAnswer[] {
    return [...this.kept.values()].map(({ answer }) => answer);
  }

  private drop(key: string): void {
    this.chars -= this.kept.get(key)?.chars ?? 0;
    this.kept.delete(key);
  }
}
