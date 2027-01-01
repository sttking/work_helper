// What keeps an image from Claude while image attachment is closed to the turn's person. Claude Code has no switch for it: its
// file reading also reads text, and a rule that denies image files denies them to the shell's programs too.

/** The name under which `toolsOff` says that no image is shown: the self-run loop's shell command for looking at one. */
export const VIEW = 'view';

export const imagesClosed = (toolsOff: string[] = []): boolean => toolsOff.includes(VIEW);

/** Claude Code's own tools whose result can carry an image: `Bash` shows one that a command prints as a `data:` address. */
export const SHOWS_IMAGES = 'Read|Bash';

export const NOT_SHOWN =
  'Not shown: image attachment is closed for this person, so no image reaches you, and a PDF counts as one because its pages are ' +
  'shown as images. The file is there and unchanged. Programs in the shell can still work on it, and can take the text out of a ' +
  'PDF. Tell the person if the answer needs what the image shows.';

type Fields = Record<string, unknown>;

const fields = (v: unknown): Fields => (v != null && typeof v === 'object' ? (v as Fields) : {});

/**
 * The result to give Claude in place of one that carries an image; undefined where it carries none. Of `Read` only the kinds
 * known to be text pass, so a kind a later Claude Code adds is not shown.
 */
export function withoutImages(toolName: string, toolInput: unknown, response: unknown): unknown {
  const r = fields(response);
  if (toolName === 'Bash') return r.isImage === true ? { ...r, stdout: NOT_SHOWN, isImage: false } : undefined;
  if (toolName !== 'Read' || typeof response === 'string' || r.type === 'text' || r.type === 'file_unchanged') return undefined;
  if (r.type === 'notebook') {
    const file = fields(r.file);
    const cells = Array.isArray(file.cells) ? file.cells : [];
    let left = false;
    const kept = cells.map((cell) => {
      const { outputs, ...rest } = fields(cell);
      if (!Array.isArray(outputs)) return cell;
      return {
        ...rest,
        outputs: outputs.map((output) => {
          const { image, ...others } = fields(output);
          if (image == null) return output;
          left = true;
          return { ...others, text: [others.text, NOT_SHOWN].filter(Boolean).join('\n') };
        }),
      };
    });
    return left ? { ...r, file: { ...file, cells: kept } } : undefined;
  }
  const filePath = String(fields(toolInput).file_path ?? '');
  return { type: 'text', file: { filePath, content: NOT_SHOWN, numLines: 1, startLine: 1, totalLines: 1 } };
}

/**
 * The words with no file mention in them. Claude Code opens a file named as `@name` by itself, an image too, with no tool call.
 * It takes an `@` only at the start of a word, so one after a backslash stays a word and Claude reads the file with its tool.
 */
export function plainMentions(text: string): string {
  return text.replace(/(^|\s)@/g, '$1\\@');
}
