import type { HTMLAttributes, ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from './cx';
import { Icon } from './Icon';

export type AttachmentKind = 'image' | 'document';

/** The badge text: the extension in capitals, at most five letters; `FILE` when there is none. */
export function extLabel(filename: string): string {
  const dot = filename.lastIndexOf('.');
  if (dot < 0 || dot === filename.length - 1) return 'FILE';
  return filename.substring(dot + 1).toUpperCase().slice(0, 5);
}

export function formatSize(bytes: number | undefined): string {
  if (bytes === undefined) return '';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}

interface Props {
  name: string;
  /** Bytes; the second line. */
  size?: number;
  /** Replaces the size on the second line (the first line of a folded paste). */
  sub?: ReactNode;
  /** Replaces the extension badge. */
  badge?: string;
  /** Hover text; the name by default. */
  title?: string;
  /** `image` with `thumbUrl` is the 56px thumbnail; anything else is the pill. */
  kind?: AttachmentKind;
  thumbUrl?: string;
  /** The 9rem thumbnail of a sent picture. With no `thumbUrl` yet it keeps its place empty. */
  large?: boolean;
  /** The bytes behind `thumbUrl` do not draw. */
  onThumbError?: () => void;
  uploading?: boolean;
  /** Shows the ×. Not on a link chip — that one is a record. */
  onRemove?: () => void;
  /** A download link (a file made for the answer). Wins over `onOpen`. */
  href?: string;
  /** A pressable chip (a folded paste that unfolds in place, a picture shown large, a document shown beside the chat). */
  onOpen?: () => void;
  /** The file that `onOpen` opens beside the chat, by its whole name; it may then be opened on the person's words too (`data-looks`). */
  opens?: string;
  className?: string;
  testId?: string;
}

/** One attached file. The chip never uploads or deletes — the caller owns the file and passes its state in. */
export function AttachmentChip({ name, size, sub, badge, title = name, kind = 'document', thumbUrl, large, onThumbError, uploading, onRemove, href, onOpen, opens, className, testId }: Props) {
  const image = kind === 'image' && (thumbUrl !== undefined || large === true) && href === undefined;
  const classes = cx('attachment-chip', image ? 'attachment-chip--image' : 'attachment-chip--document',
    image && large && 'attachment-chip--large', uploading && 'attachment-chip--uploading', href !== undefined && 'attachment-chip--link',
    href === undefined && onOpen !== undefined && !image && (onRemove === undefined ? 'attachment-chip--button' : 'attachment-chip--opens'), className);
  const looks = opens === undefined ? {} : { 'data-looks': 'keeps', 'data-opens': opens };
  // A <button> may hold only phrasing content, so its meta is a span.
  const Meta = href === undefined && onOpen !== undefined ? 'span' : 'div';
  const thumb = thumbUrl !== undefined && <img className="attachment-chip__thumb" src={thumbUrl} alt={name} onError={onThumbError} />;
  const body = image && onOpen !== undefined ? (
    // Its × stands beside the press, not in it — a button holds no button.
    <button type="button" {...looks} className="attachment-chip__open" title={title} aria-label={t('part.attachment.open', { name })} onClick={onOpen}>{thumb}</button>
  ) : (
    <>
      {image ? thumb : <span className="attachment-chip__icon">{badge ?? extLabel(name)}</span>}
      <Meta className="attachment-chip__meta">
        <span className="attachment-chip__name" title={name}>{name}</span>
        <span className="attachment-chip__sub">{sub ?? formatSize(size)}</span>
      </Meta>
    </>
  );

  if (href !== undefined) {
    return <a className={classes} href={href} download={name} rel="noopener" title={title} data-testid={testId}>{body}</a>;
  }
  if (onOpen !== undefined && !image && onRemove === undefined) {
    return <button type="button" {...looks} className={classes} title={title} onClick={onOpen} data-testid={testId}>{body}</button>;
  }
  return (
    <div className={classes} aria-busy={uploading || (image && thumbUrl === undefined) || undefined} data-testid={testId}>
      {onOpen !== undefined && !image
        ? <button type="button" className="attachment-chip__press" title={title} onClick={onOpen}>{body}</button> : body}
      {onRemove && (
        <button type="button" className="attachment-chip__remove" title={t('part.attachment.remove')}
          aria-label={t('part.attachment.remove')} onClick={onRemove}>
          <Icon name="close" />
        </button>
      )}
    </div>
  );
}

interface ListProps extends HTMLAttributes<HTMLDivElement> {
  /** The record under a sent message — the chips line up on the right, after the bubble. */
  sent?: boolean;
}

export function AttachmentChipList({ sent, className, ...rest }: ListProps) {
  return <div className={cx('attachment-chip-list', sent && 'attachment-chip-list--sent', className)} {...rest} />;
}
