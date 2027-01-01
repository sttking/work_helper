import { useEffect, useId, useRef, useState } from 'react';
import type { KeyboardEvent, ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from './cx';
import { Icon, type IconName } from './Icon';
import { ON_TOP, useOnTop } from './onTop';

export interface MenuItem {
  label: ReactNode;
  onSelect: () => void;
  /** Irreversible — put it last. */
  danger?: boolean;
  disabled?: boolean;
  /** Set on every item of a menu that picks one value: whether this is the one in force. */
  checked?: boolean;
  /** Why a disabled item cannot be picked. */
  tooltip?: string;
  /** One line under the label, for two items the label alone does not tell apart. */
  desc?: ReactNode;
  testId?: string;
}

export type MenuEntry = MenuItem | 'divider';

interface Props {
  /** Without a label the trigger is the ⋯ icon named "More actions". */
  label?: ReactNode;
  /** The trigger is this icon alone, named by `label` (then a string) — a create [+] beside a search box. */
  icon?: IconName;
  items: MenuEntry[];
  size?: 'xs' | 'sm' | 'md';
  variant?: 'dark' | 'ghost' | 'primary';
  /** Line the list up with the trigger's left edge — for a trigger at the left of its row. */
  alignStart?: boolean;
  /** Open the list upward when there is room — without it the list goes up only when it does not fit below. */
  up?: boolean;
  defaultOpen?: boolean;
  className?: string;
}

/**
 * A button that drops a list of actions. Esc, a click outside or picking an item closes it; arrows move between items. The list
 * stands over the whole screen, so no scroll box, fade or stacking order around the trigger cuts it.
 */
export function Menu({ label, icon: iconName, items, size = 'sm', variant, alignStart, up, defaultOpen = false, className }: Props) {
  const [open, setOpen] = useState(defaultOpen);
  const rootRef = useRef<HTMLDivElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const listRef = useRef<HTMLDivElement>(null);
  const listId = useId();
  const icon = label === undefined || iconName !== undefined;

  const enabledItems = () => Array.from(listRef.current?.querySelectorAll<HTMLButtonElement>('.menu__item:not(:disabled)') ?? []);

  useEffect(() => {
    if (!open) return;
    const onDown = (ev: MouseEvent) => {
      if (rootRef.current && !rootRef.current.contains(ev.target as Node)) setOpen(false);
    };
    document.addEventListener('mousedown', onDown);
    return () => document.removeEventListener('mousedown', onDown);
  }, [open]);

  useOnTop({ open, anchor: triggerRef, list: listRef, start: alignStart, up, onAway: () => {
    setOpen(false);
    // Focusing would scroll the box back to the trigger just scrolled away.
    if (listRef.current?.contains(document.activeElement)) triggerRef.current?.focus({ preventScroll: true });
  } });

  const close = (refocus: boolean) => {
    setOpen(false);
    if (refocus) triggerRef.current?.focus();
  };

  const toggle = () => {
    const next = !open;
    setOpen(next);
    // Focus the first item once the list is drawn, so arrows work straight away.
    if (next) requestAnimationFrame(() => enabledItems()[0]?.focus());
  };

  const onListKey = (ev: KeyboardEvent<HTMLDivElement>) => {
    const nodes = enabledItems();
    const at = nodes.indexOf(document.activeElement as HTMLButtonElement);
    const go = (i: number) => { ev.preventDefault(); nodes[(i + nodes.length) % nodes.length]?.focus(); };
    if (ev.key === 'ArrowDown') go(at + 1);
    else if (ev.key === 'ArrowUp') go(at - 1);
    else if (ev.key === 'Home') go(0);
    else if (ev.key === 'End') go(nodes.length - 1);
    else if (ev.key === 'Tab') close(false);
  };

  const onRootKey = (ev: KeyboardEvent<HTMLDivElement>) => {
    if (ev.key === 'Escape' && open) {
      ev.preventDefault();
      ev.stopPropagation();
      close(true);
    } else if (ev.key === 'ArrowDown' && !open && ev.target === triggerRef.current) {
      ev.preventDefault();
      toggle();
    }
  };

  const name = iconName !== undefined && typeof label === 'string' ? label : t('part.moreActions');
  return (
    <div ref={rootRef} className={cx('menu', className)} onKeyDown={onRootKey}>
      <button ref={triggerRef} type="button"
        className={cx('button', `button--${size}`, `button--${variant ?? (icon ? 'ghost' : 'dark')}`, icon && 'button--square',
          'menu__trigger', icon && 'menu__trigger--icon')}
        aria-haspopup="menu" aria-expanded={open} aria-controls={listId}
        aria-label={icon ? name : undefined} data-tooltip={icon ? name : undefined} onClick={toggle}>
        {icon ? <Icon name={iconName ?? 'more'} /> : label}
      </button>
      <div ref={listRef} id={listId} role="menu" hidden={!open} popover={ON_TOP} onKeyDown={onListKey}
        className={cx('menu__list', alignStart && 'menu__list--start', up && 'menu__list--up')}>
        {items.map((item, i) => item === 'divider'
          ? <div key={i} className="menu__divider" role="separator" />
          : (
            <button key={i} type="button" role={item.checked === undefined ? 'menuitem' : 'menuitemradio'} aria-checked={item.checked}
              disabled={item.disabled} data-tooltip={item.tooltip} data-testid={item.testId}
              className={cx('menu__item', item.danger && 'menu__item--danger')}
              onClick={() => { close(true); item.onSelect(); }}>
              {item.label}
              {item.desc !== undefined && <span className="menu__desc">{item.desc}</span>}
            </button>
          ))}
      </div>
    </div>
  );
}
