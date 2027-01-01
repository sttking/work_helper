import { socketToken } from '../auth/token';
import { LOST, VoiceError } from './why';

// The voice model at the other end of `/api/voice` (AGH-I46): sound both ways, and the tools this screen carries out for it.

export interface VoiceTool {
  name: string;
  description: string;
  /** JSON Schema of the arguments. */
  parameters?: Record<string, unknown>;
}

/** When the model speaks of a tool's result: never, once it is done speaking, or at once. */
export type When = 'silent' | 'idle' | 'now';

/**
 * What happens in a talk. `noticed`: a voice was heard. `nod`: it ended too soon to matter. `stopped`: the sound was stopped for it.
 * `meant`, `notMeant`: whom the model said it was for; `noAnswer`: it did not say. `wentOn`: the model was asked to say the rest.
 * `lapsed`: it said nothing where it owed words. `step`: a tool ran. `gap`: the sound ran out in the middle of what was being said.
 * `left`: it gave up what it was saying, since the person went somewhere else on the screen.
 * `pause`: nothing was heard from one thing it said to the next, while it was at work and nobody spoke.
 * `spoke`: the person's words were over, after so long. `answered`: the first sound for them came, so long after their last word.
 */
export type Happening = 'noticed' | 'nod' | 'stopped' | 'meant' | 'notMeant' | 'noAnswer' | 'wentOn' | 'lapsed' | 'step' | 'gap' | 'pause' | 'left'
  | 'spoke' | 'answered';

/**
 * How it came that words got no answer. `judged`: the model said that they were not for it. `empty`: it ended its turn with nothing in it.
 * `silent`: nothing came in time. `heard`: nor then, but it had written down what it heard. `dropped`: sound came and was thrown away.
 */
export type Unanswered = 'judged' | 'empty' | 'silent' | 'heard' | 'dropped';

/** Which tool ran, and in one word of a fixed list how it came out. The server leaves out what it does not know. */
export interface StepNote { tool: string; outcome: string }

export interface ModelEvents {
  onSound: (pcm: ArrayBuffer) => void;
  /** The model gave up what it was saying because a person spoke. */
  onInterrupted: () => void;
  onTurnEnd: () => void;
  onToolCall: (call: { id: string; name: string; args: Record<string, unknown> }) => void;
  /** The model no longer wants these tools carried out. */
  onToolCancelled?: (ids: string[]) => void;
  /** What the person or the model said, in pieces. */
  onHeard?: (text: string) => void;
  onSaid?: (text: string) => void;
  /** Once, last. `reason` is a code (`why.ts`); empty when this screen closed it. */
  onClosed: (reason: string) => void;
}

export interface Model {
  hear: (pcm: Int16Array) => void;
  speechStart: () => void;
  speechEnd: () => void;
  /** Words given to the model as the person's turn. */
  tell: (text: string) => void;
  answerTool: (id: string, name: string, result: unknown, when?: When) => void;
  /** Tells the server's log what the voice did and how long it took: a name of {@link Happening}, never words. */
  note: (what: Happening, ms?: number, detail?: StepNote | { why: Unanswered }) => void;
  close: () => void;
}

export async function openModel(setup: { instructions: string; tools: VoiceTool[]; /** Left out, the voice the person picked. */ voice?: string }, events: ModelEvents): Promise<Model> {
  const token = await socketToken();
  if (token === null) throw new VoiceError('auth.required');
  const ws = new WebSocket(`${window.location.protocol === 'https:' ? 'wss:' : 'ws:'}//${window.location.host}/api/voice`);
  ws.binaryType = 'arraybuffer';
  const send = (frame: unknown) => { if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(frame)); };
  let failure = '';
  let closing = false;
  // An older server ends the connection at a frame it does not know.
  let notes = false;

  await new Promise<void>((resolve, reject) => {
    let ready = false;
    ws.onopen = () => send({ op: 'start', token, ...setup });
    ws.onclose = () => {
      if (ready) events.onClosed(failure || (closing ? '' : LOST));
      else reject(new VoiceError(failure || LOST));
    };
    ws.onmessage = ({ data }: MessageEvent<string | ArrayBuffer>) => {
      if (typeof data !== 'string') return events.onSound(data);
      const frame = JSON.parse(data) as { op: string; id: string; ids: string[]; name: string; args: Record<string, unknown>; text: string; notes?: boolean; error?: { code?: string } };
      switch (frame.op) {
        case 'ready': ready = true; notes = frame.notes === true; return resolve();
        case 'interrupted': return events.onInterrupted();
        case 'turnEnd': return events.onTurnEnd();
        case 'toolCall': return events.onToolCall({ id: frame.id, name: frame.name, args: frame.args });
        case 'toolCancelled': return events.onToolCancelled?.(frame.ids);
        case 'heard': return events.onHeard?.(frame.text);
        case 'said': return events.onSaid?.(frame.text);
        case 'error': failure = frame.error?.code ?? LOST; return undefined;
        default: return undefined;
      }
    };
  });

  return {
    hear: (pcm) => { if (ws.readyState === WebSocket.OPEN) ws.send(pcm); },
    speechStart: () => send({ op: 'speechStart' }),
    speechEnd: () => send({ op: 'speechEnd' }),
    tell: (text) => send({ op: 'text', text }),
    answerTool: (id, name, result, when) => send({ op: 'toolResult', id, name, result, ...(when ? { when } : {}) }),
    note: (what, ms, detail) => { if (notes) send({ op: 'note', what, ...(ms === undefined ? {} : { ms: Math.round(ms) }), ...detail }); },
    close: () => {
      closing = true;
      ws.close();
    },
  };
}
