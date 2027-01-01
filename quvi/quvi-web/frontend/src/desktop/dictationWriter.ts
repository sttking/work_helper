import { DictationRefused } from './transcribe';

/** 말하는 동안 실패한 조각을 다시 보내기까지. 다 쓰면 끝낼 때 한 번 더 보낸다. */
const AGAIN_MS = [2_000, 5_000, 15_000];
/** 한꺼번에 보내는 조각 — 끊겼던 연결이 돌아왔을 때 밀린 조각이 몰리지 않게. */
const AT_ONCE = 3;

interface Piece {
  sound: Blob;
  done: boolean;
  text: string;
  why?: Error;
  tries: number;
  work: Promise<void>;
}

export interface Written {
  /** 들린 차례대로 이은 글. */
  text: string;
  /** 글이 되지 못한 조각의 수와 마지막 까닭. */
  missing: number;
  why?: string;
}

/** 한 녹음의 조각들을 말하는 동안 받아쓴다 — 답이 온 차례가 아니라 말한 차례로 잇는다. 녹음은 이 객체 안에만 있다. */
export class DictationWriter {
  private pieces: Piece[] = [];
  private readonly gone = new AbortController();
  private ending = false;
  private sending = 0;
  private waiting: (() => void)[] = [];
  private wake: (() => void)[] = [];

  constructor(private readonly send: (sound: Blob, signal: AbortSignal) => Promise<string>) {}

  add(sound: Blob): void {
    const piece: Piece = { sound, done: false, text: '', tries: 0, work: Promise.resolve() };
    this.pieces.push(piece);
    piece.work = this.write(piece);
  }

  /** 더 말하지 않는다 — 남은 답을 기다린다. */
  async finish(): Promise<Written> {
    this.ending = true;
    for (const go of this.wake.splice(0)) go();
    for (const piece of this.pieces) {
      // 말하는 동안 포기한 조각 — 그 사이 연결이 돌아왔을 수 있다.
      const work = piece.work;
      piece.work = work.then(() => (!piece.done && piece.tries > AGAIN_MS.length ? this.write(piece) : undefined));
    }
    return this.settled();
  }

  /** 녹음과 글을 버리고 가던 요청을 끊는다. */
  drop(): void {
    this.gone.abort();
    for (const go of [...this.wake.splice(0), ...this.waiting.splice(0)]) go();
    this.pieces = [];
  }

  private async settled(): Promise<Written> {
    await Promise.all(this.pieces.map((p) => p.work));
    const missing = this.pieces.filter((p) => !p.done);
    return {
      text: this.pieces.map((p) => p.text).filter(Boolean).join(' '),
      missing: missing.length,
      why: missing.at(-1)?.why?.message,
    };
  }

  private async write(piece: Piece): Promise<void> {
    for (;;) {
      if (!(await this.once(piece)) || this.gone.signal.aborted) return;
      const pause = AGAIN_MS[piece.tries - 1];
      if (pause === undefined) return;
      if (this.ending) {
        // 사람이 기다린다 — 처음 실패한 조각만 곧바로 한 번 더.
        if (piece.tries > 1) return;
      } else {
        await new Promise<void>((resolve) => {
          const timer = setTimeout(resolve, pause);
          this.wake.push(() => { clearTimeout(timer); resolve(); });
        });
      }
    }
  }

  /** @returns 다시 보내 볼 만한 실패인가 */
  private async once(piece: Piece): Promise<boolean> {
    if (this.sending >= AT_ONCE) await new Promise<void>((resolve) => this.waiting.push(resolve));
    else this.sending++;
    try {
      if (this.gone.signal.aborted || piece.done) return false;
      piece.tries++;
      piece.text = await this.send(piece.sound, this.gone.signal);
      piece.done = true;
      return false;
    } catch (e) {
      piece.why = e instanceof Error ? e : new Error(String(e));
      return !(e instanceof DictationRefused && e.final);
    } finally {
      // 자리를 다음 조각에게 넘긴다.
      const next = this.waiting.shift();
      if (next) next();
      else this.sending--;
    }
  }
}
