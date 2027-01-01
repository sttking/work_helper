import { t } from '../../i18n';

// What a person attaches to a conversation or sends in a room (CW-I21). The deployment sets the limits and the server says them
// (`features.attachmentLimits`); one it does not say does not exist, and by default there is none. The files held count — the ones sent
// on earlier turns too, though their chips left the input. The server stays the authority (SessionService#upload); this only spares a
// doomed upload.

/** Sizes in bytes. A limit left out does not exist. */
export interface AttachmentLimits {
  maxFiles?: number;
  /** One document, text or image file. */
  maxFileBytes?: number;
  /** The documents and text files together. */
  maxTotalBytes?: number;
  /** One video or sound file. */
  maxMediaBytes?: number;
  /** The files one message between people carries. */
  maxRoomFiles?: number;
  /** The largest file the server's disk had room for when it was asked. */
  roomBytes?: number;
  /** Lower case, without the dot. Left out, no kind is refused. */
  blockedExtensions?: string[];
}
const MEDIA_EXTENSIONS = ['.mp4', '.m4v', '.mov', '.webm', '.ogv', '.mp3', '.m4a', '.wav', '.ogg', '.oga'];
const IMAGE_TYPES = ['image/png', 'image/jpeg', 'image/webp', 'image/gif'];
const IMAGE_EXTENSIONS = ['.png', '.jpg', '.jpeg', '.webp', '.gif'];

/** A file the conversation already holds — carried by an earlier message, attached and not sent yet, or still uploading. */
export interface Held {
  name: string;
  size?: number;
}

/** An image by its type or its extension — by the extension alone, a renamed image would go in as a document. */
export function isImage(file: { name: string; type?: string }): boolean {
  const name = file.name.toLowerCase();
  return IMAGE_TYPES.includes((file.type ?? '').toLowerCase()) || IMAGE_EXTENSIONS.some((ext) => name.endsWith(ext));
}

/** A video or sound file. */
const isMedia = (file: { name: string }) => MEDIA_EXTENSIONS.some((ext) => file.name.toLowerCase().endsWith(ext));
const isDocument = (file: { name: string; type?: string }) => !isImage(file) && !isMedia(file);
const over = (value: number, max: number | undefined): max is number => max !== undefined && value > max;

/**
 * The files a paste attaches; empty when the paste is text alone. Excel and Word put the copied range on
 * the clipboard as text and HTML and also as a picture — attaching the picture would drop the text cells. Text with HTML that
 * holds no `<img>` is a text copy; a cell with a picture carries the picture in the HTML. A web "copy image" has no text, and
 * a screenshot or a copied file has neither.
 */
export function pastedFiles(data: Pick<DataTransfer, 'getData' | 'items'> | null): File[] {
  if (!data) return [];
  const plain = data.getData('text/plain');
  const html = data.getData('text/html');
  const copiedText = !!plain && !!html && !/<img[\s>]/i.test(html);
  const files = Array.from(data.items ?? []).filter((it) => it.kind === 'file');
  if (files.length === 0 || copiedText) return [];
  return files.map((it) => it.getAsFile()).filter((f): f is File => f !== null);
}

/** Files are being dragged (not text or a link). */
export function carriesFiles(data: Pick<DataTransfer, 'types'> | null): boolean {
  return Array.from(data?.types ?? []).includes('Files');
}

/**
 * Splits picked, pasted or dropped files into the ones to upload and the reasons the rest were refused, in order — `held` is
 * what the conversation already holds. `images` is whether image attachment is open to the person (CW-I20): closed, an image is
 * refused by every way in. `noRoom` repeats, once each, the refusals that taking a held file out may lift.
 */
export function admit(files: File[], held: Held[], images = false, limits: AttachmentLimits = {}): { accepted: File[]; refused: string[]; noRoom: string[] } {
  const accepted: File[] = [];
  const refused: string[] = [];
  const noRoom = new Set<string>();
  const full = (reason: string) => { refused.push(reason); noRoom.add(reason); };
  let count = held.length;
  let documentBytes = held.filter(isDocument).reduce((n, h) => n + (h.size ?? 0), 0);
  for (const file of files) {
    const document = isDocument(file);
    const blocked = limits.blockedExtensions?.some((ext) => file.name.toLowerCase().endsWith(`.${ext}`)) === true;
    const tooLarge = sizeRefusal(file, limits);
    if (isImage(file) && !images) {
      refused.push(t('session.attach.imagesClosed', { name: file.name || file.type }));
    } else if (blocked) {
      refused.push(t('session.attach.unsupported', { name: file.name || file.type }));
    } else if (over(count + 1, limits.maxFiles)) {
      full(t('session.attach.maxFiles', { n: limits.maxFiles }));
    } else if (tooLarge !== null) {
      refused.push(tooLarge);
    } else if (document && over(documentBytes + file.size, limits.maxTotalBytes)) {
      full(t('session.attach.totalTooLarge', { limit: formatLimit(limits.maxTotalBytes), name: file.name }));
    } else {
      accepted.push(file);
      count += 1;
      if (document) documentBytes += file.size;
    }
  }
  return { accepted, refused, noRoom: [...noRoom] };
}

function sizeRefusal(file: File, limits: AttachmentLimits): string | null {
  const max = isMedia(file) ? limits.maxMediaBytes : limits.maxFileBytes;
  if (over(file.size, max)) return t('session.attach.fileTooLarge', { limit: formatLimit(max), name: file.name });
  return over(file.size, limits.roomBytes) ? t('session.attach.noRoomFor', { name: file.name }) : null;
}

/** The files one message to people may carry — any kind, since a person opens them. */
export function admitToRoom(files: File[], held: Held[], limits: AttachmentLimits = {}): { accepted: File[]; refused: string[] } {
  const accepted: File[] = [];
  const refused: string[] = [];
  for (const file of files) {
    const tooLarge = sizeRefusal(file, limits);
    if (over(held.length + accepted.length + 1, limits.maxRoomFiles)) refused.push(t('rooms.files.max', { n: limits.maxRoomFiles }));
    else if (tooLarge !== null) refused.push(tooLarge);
    else accepted.push(file);
  }
  return { accepted, refused: [...new Set(refused)] };
}

/** 1MB and above in MB, below in KB. */
export function formatLimit(bytes: number): string {
  if (bytes >= 1024 * 1024) {
    const mb = bytes / 1024 / 1024;
    return `${mb % 1 === 0 ? mb : mb.toFixed(1)}MB`;
  }
  return `${Math.floor(bytes / 1024)}KB`;
}
