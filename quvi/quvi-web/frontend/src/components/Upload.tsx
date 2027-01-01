import { useEffect, useId, useRef, useState, type DragEvent, type ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from './cx';
import { Icon } from './Icon';

interface Props {
  onFile?: (file: File) => void;
  /**
   * Takes a whole folder: the picker chooses a folder and every file in it comes here, each with its `webkitRelativePath`; a
   * drop gives the dropped files without their folders. `onFile` is not called.
   */
  onFiles?: (files: File[]) => void;
  directory?: boolean;
  /** File types as for `<input accept>`. Its `.ext` entries also gate a drop — a dropped file skips the picker's filter. */
  accept?: string;
  /** A dropped file `accept` turns away; tell the person (a toast), since nothing else happens. */
  onReject?: (file: File) => void;
  title?: ReactNode;
  subtitle?: ReactNode;
  id?: string;
  className?: string;
}

function accepts(accept: string | undefined, file: File): boolean {
  const exts = (accept ?? '').split(',').map((x) => x.trim().toLowerCase()).filter((x) => x.startsWith('.'));
  return exts.length === 0 || exts.some((ext) => file.name.toLowerCase().endsWith(ext));
}

/** Drop a file or pick one — or, with `directory`, a folder. Shows the chosen file's (or folder's) name. */
export function Upload({ onFile, onFiles, directory, accept, onReject, title, subtitle, id, className }: Props) {
  const fallback = useId();
  const inputId = id ?? fallback;
  const input = useRef<HTMLInputElement>(null);
  const [over, setOver] = useState(false);
  const [name, setName] = useState('');

  // No JSX attribute for it — React passes it through, the DOM types do not know it.
  useEffect(() => {
    if (directory) input.current?.setAttribute('webkitdirectory', '');
    else input.current?.removeAttribute('webkitdirectory');
  }, [directory]);

  const take = (file: File) => {
    setName(file.name);
    onFile?.(file);
  };
  const takeAll = (files: File[]) => {
    if (files.length === 0) return;
    const top = files[0].webkitRelativePath.split('/')[0];
    setName(top || files.map((f) => f.name).join(', '));
    onFiles?.(files);
  };
  const enter = (ev: DragEvent) => {
    ev.preventDefault();
    setOver(true);
  };

  return (
    <div className={cx('upload', over && 'upload--dragover', className)} data-takes-files
      onDragEnter={enter} onDragOver={enter}
      onDragLeave={(ev) => {
        ev.preventDefault();
        // Leaving for a child is not leaving the area — without this the mark flickers over the label and button.
        if (!ev.currentTarget.contains(ev.relatedTarget as Node | null)) setOver(false);
      }}
      onDrop={(ev) => {
        ev.preventDefault();
        setOver(false);
        if (directory) {
          takeAll(Array.from(ev.dataTransfer.files));
          return;
        }
        const file = ev.dataTransfer.files[0];
        if (!file) return;
        if (accepts(accept, file)) take(file);
        else onReject?.(file);
      }}>
      <div className="upload__inner">
        <div className="upload__icon-circle"><Icon name="upload" className="upload__icon" /></div>
        <label className="upload__label" htmlFor={inputId}>
          <span className="upload__title">{title ?? t('part.upload.title')}</span>
          {subtitle != null && <p className="upload__subtitle">{subtitle}</p>}
        </label>
        <input ref={input} id={inputId} type="file" className="upload__input" accept={accept} multiple={directory}
          onChange={(e) => {
            if (directory) {
              takeAll(Array.from(e.target.files ?? []));
              return;
            }
            const file = e.target.files?.[0];
            if (file) take(file);
          }} />
        {/* A button, not a label: the input is hidden, so only a button is reachable by Tab. */}
        <button type="button" className="upload__select-btn" onClick={() => input.current?.click()}>{t('part.upload.select')}</button>
        <p className="upload__subtitle" hidden={!name}>{name}</p>
      </div>
    </div>
  );
}
