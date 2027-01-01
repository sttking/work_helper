import { useEffect, useRef, useState } from 'react';
import { t } from '../i18n';
import { loadMonaco } from '../libs';
import { onSize, sizeNow } from '../screen/size';
import { useTheme } from '../theme';
import { cx } from './cx';
import { showAlert } from './Toast';

interface MonacoEditor {
  getValue(): string;
  setValue(v: string): void;
  updateOptions(o: object): void;
  getModel(): object | null;
  onDidChangeModelContent(fn: () => void): { dispose(): void };
  dispose(): void;
}
interface Monaco {
  editor: {
    create(el: HTMLElement, o: object): MonacoEditor;
    setTheme(name: string): void;
    setModelLanguage(model: object, lang: string): void;
  };
}

const textPx = () => 14 * sizeNow() / 100;

const LANGUAGES: Record<string, string> = { json: 'json', yaml: 'yaml', yml: 'yaml', sql: 'sql', md: 'markdown' };

// 한 번의 실패를 기다리던 편집기가 여럿이어도 사람에게는 한 번만 알린다.
let notified: unknown = null;

interface Props {
  value: string;
  onChange?: (value: string) => void;
  language?: string;
  readOnly?: boolean;
  /** 표처럼 열이 자리로 뜻을 갖는 내용은 접지 않는다. */
  wrap?: boolean;
  /** `field` 는 폼의 코드 칸(입력칸과 같은 테두리), `sql` 은 SQL 자동완성 칸, 없으면 부모를 채운다. */
  variant?: 'field' | 'sql';
  /** px. 없으면 부모의 높이를 채운다. */
  height?: number;
  ariaLabel?: string;
  className?: string;
}

/** web_quvi `MonacoEditorWrapper` 와 같은 설정의 Monaco. 못 띄우면 같은 자리에 맨 textarea 가 서서 그래도 고칠 수 있다. */
export function CodeEditor({ value, onChange, language, readOnly, wrap = true, variant, height, ariaLabel, className }: Props) {
  const host = useRef<HTMLDivElement>(null);
  const editor = useRef<MonacoEditor | null>(null);
  const monaco = useRef<Monaco | null>(null);
  const changed = useRef(onChange);
  changed.current = onChange;
  const [failed, setFailed] = useState(false);
  const theme = useTheme() === 'dark' ? 'vs-dark' : 'vs';
  const lang = LANGUAGES[language ?? ''] ?? language ?? 'plaintext';

  useEffect(() => {
    let disposed = false;
    loadMonaco().then((m) => {
      // 받는 동안 닫혔으면 만들지 않는다 — 만들면 주인 없는 편집기가 남는다
      if (disposed || host.current === null) return;
      monaco.current = m as Monaco;
      const ed = monaco.current.editor.create(host.current, {
        value, language: lang, theme, readOnly, wordWrap: wrap ? 'on' : 'off', ariaLabel,
        automaticLayout: true, minimap: { enabled: false }, scrollBeyondLastLine: false, fontSize: textPx(),
        fontFamily: "'JetBrains Mono', Consolas, Monaco, monospace", tabSize: 4, renderWhitespace: 'all', lineNumbers: 'on',
        folding: true, padding: { bottom: 10 },
        // 편집기가 끝까지 내려가면 휠을 바깥으로 넘긴다 — 읽기 전용 상자 위에서 page 스크롤이 멎지 않게
        scrollbar: { verticalScrollbarSize: 10, horizontalScrollbarSize: 10, alwaysConsumeMouseWheel: false },
      });
      ed.onDidChangeModelContent(() => changed.current?.(ed.getValue()));
      editor.current = ed;
    }, (e) => {
      if (disposed) return;
      setFailed(true);
      if (e !== notified) {
        notified = e;
        showAlert(t('part.codeEditor.loadFailed'), 'error');
      }
    });
    return () => {
      disposed = true;
      editor.current?.dispose();
      editor.current = null;
    };
  }, []); // eslint-disable-line react-hooks/exhaustive-deps -- 만든 뒤의 값·언어·테마는 아래 효과들이 옮긴다

  useEffect(() => {
    const ed = editor.current;
    if (ed !== null && ed.getValue() !== value) ed.setValue(value);
  }, [value]);
  useEffect(() => { editor.current?.updateOptions({ readOnly, wordWrap: wrap ? 'on' : 'off' }); }, [readOnly, wrap]);
  useEffect(() => { monaco.current?.editor.setTheme(theme); }, [theme]);
  useEffect(() => onSize(() => editor.current?.updateOptions({ fontSize: textPx() })), []);
  useEffect(() => {
    const model = editor.current?.getModel();
    if (model) monaco.current!.editor.setModelLanguage(model, lang);
  }, [lang]);

  return (
    <div className={cx(variant === 'field' && 'code-field', variant === 'sql' && 'sql-input', className)}
      style={height === undefined ? undefined : { height }}>
      {failed
        ? <textarea className="code-field__fallback" value={value} readOnly={readOnly} aria-label={ariaLabel}
            onChange={(e) => onChange?.(e.target.value)} />
        : <div ref={host} className="code-editor__wrapper" />}
    </div>
  );
}
