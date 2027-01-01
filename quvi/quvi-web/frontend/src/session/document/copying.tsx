import type { KeyboardEvent } from 'react';
import { t } from '../../i18n';
import { extLabel } from '../../components/AttachmentChip';
import { CodeCopyBar } from '../../components/CodeCopy';
import { showAlert } from '../../components/Toast';
import type { PlainText } from './plainFile';

/** 글로 된 파일 위의 [형식 · 복사] — 그린 모양이 아니라 파일의 글을 복사한다. 앞부분만 읽었으면 그만큼만이라고 말한다. */
export function FileCopyBar({ title, text, cut = false }: { title: string } & Pick<PlainText, 'text'> & Partial<PlainText>) {
  if (text === '') return null;
  return (
    <CodeCopyBar className="document-copy" data-testid="document-copy" lang={extLabel(title).toLowerCase()} text={text}
      label={t(cut ? 'document.copyShown' : 'document.copyAll')}
      onCopied={cut ? () => showAlert(t('document.copiedShown'), 'warning') : undefined} />
  );
}

/** Ctrl+A(⌘A)가 화면 전체가 아니라 이 파일의 글만 고르게 한다. */
export function selectInside(e: KeyboardEvent<HTMLElement>, all: Element | null = e.currentTarget): boolean {
  // 한글 자판이면 key 가 'ㅁ' 이다.
  if (!(e.ctrlKey || e.metaKey) || e.altKey || e.shiftKey || (e.code !== 'KeyA' && e.key.toLowerCase() !== 'a')) return false;
  e.preventDefault();
  if (all !== null) window.getSelection()?.selectAllChildren(all);
  return true;
}
