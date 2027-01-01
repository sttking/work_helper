import type { ReactNode } from 'react';
import { flushSync } from 'react-dom';
import { createRoot } from 'react-dom/client';
import type { Root } from 'react-dom/client';
import { t } from '../i18n';
import { Button } from './Button';
import { cx } from './cx';
import { Icon, type IconName } from './Icon';
import { endsWithPage } from './takeDown';

export type ToastType = 'success' | 'error' | 'warning' | 'info';

const ICONS: Record<ToastType, IconName> = { success: 'check', error: 'markAlert', warning: 'markAlert', info: 'markInfo' };

export interface ToastAction {
  label: string;
  onPress: () => void;
}

interface ToastProps extends Pick<ToastOptions, 'detail' | 'icon' | 'urgent' | 'action'> {
  message: string;
  type: ToastType;
  /** Where pressing the message goes — a plain `<a>`, so the shell's link handling swaps the screen. */
  href?: string;
  removing?: boolean;
  onClose?: () => void;
  onOpen?: () => void;
}

/** One toast's markup. Screens call `showAlert()`; this and `ToastStack` are exported for the specimen page. */
export function Toast({ message, detail, type, icon, urgent = isUrgent(type), action, href, removing, onClose, onOpen }: ToastProps) {
  return (
    <div className={cx('toast', `toast--${type}`, href !== undefined && 'toast--link', action && 'toast--action', removing && 'toast--removing')} role={urgent ? 'alert' : 'status'}>
      <span className="toast__icon"><Icon name={icon ?? ICONS[type]} /></span>
      <div className="toast__words">
        {href !== undefined
          ? <a className="toast__message" href={href} onClick={onOpen}>{message}</a>
          : <span className="toast__message">{message}</span>}
        {detail !== undefined && <span className="toast__detail">{detail}</span>}
      </div>
      {action && <Button variant="primary" size="sm" className="toast__action" onClick={action.onPress}>{action.label}</Button>}
      <button type="button" className="toast__close" aria-label={t('part.close')} onClick={onClose}>
        <Icon name="close" size="sm" />
      </button>
    </div>
  );
}

export function ToastStack({ children, className }: { children: ReactNode; className?: string }) {
  return <div className={cx('toast-container', className)}>{children}</div>;
}

export interface ToastOptions {
  /** Pressing the message opens this address and the toast leaves at once. */
  href?: string;
  /** A second line under `message`, which is then a title without a full stop. */
  detail?: string;
  /** In place of the type's own. */
  icon?: IconName;
  /** Read out at once and told to the small window, as `error` and `warning` always are. */
  urgent?: boolean;
  /** One button. The toast leaves when it is pressed. */
  action?: ToastAction;
}

interface Entry extends ToastOptions { id: number; message: string; type: ToastType; removing: boolean }

const isUrgent = (type: ToastType) => type === 'error' || type === 'warning';

// Matches the slide-out animation in toast.css.
const LEAVE_MS = 300;
// The oldest one leaves when a fourth comes — a burst of notices must not wall off the corner.
const MAX_SHOWN = 3;

let root: Root | null = null;
let host: HTMLDivElement | null = null;
let entries: Entry[] = [];
let seq = 0;

function draw() {
  // A toast's timer can outlive its page — a test file's document is gone before the six seconds are.
  if (typeof document === 'undefined') return;
  if (host === null) {
    host = document.createElement('div');
    root = createRoot(host);
    endsWithPage(clearAlerts);
  }
  if (!host.isConnected) document.body.appendChild(host);
  const shown = entries;
  flushSync(() => root!.render(
    <ToastStack>{shown.map(({ id, action, ...e }) => (
      <Toast key={id} {...e} action={action && { ...action, onPress: () => press(id) }}
        onClose={() => dismiss(id)} onOpen={() => drop(id)} />
    ))}</ToastStack>,
  ));
}

function dismiss(id: number) {
  const entry = entries.find((e) => e.id === id);
  if (!entry || entry.removing) return;
  entries = entries.map((e) => (e.id === id ? { ...e, removing: true } : e));
  draw();
  setTimeout(() => {
    if (entries.some((e) => e.id === id)) drop(id);
  }, LEAVE_MS);
}

// The person went where it points — no slide-out over the screen they moved to.
function drop(id: number) {
  entries = entries.filter((e) => e.id !== id);
  draw();
}

// Once only: a toast that is sliding out can still be pressed.
function press(id: number) {
  const entry = entries.find((e) => e.id === id);
  if (!entry || entry.removing) return;
  dismiss(id);
  entry.action?.onPress();
}

/**
 * A passing notice at the bottom right, newest on top, at most three. It leaves by itself after `timeout` ms — 6s by default
 * for every type, notifications and action results alike (web_quvi's 3s/8s split is not kept); 0 keeps it until closed.
 */
const TOAST_MS = 6000;
// Two lines have to be read, the button reached with a pointer or the Tab key, and pressed.
const ACTION_MS = 20_000;

type AlertListener = (message: string, type: ToastType, urgent: boolean) => void;
const watching = new Set<AlertListener>();

/** Told of every notice in one text, for a second window of this page, where the toasts do not stand. */
export function onAlert(listener: AlertListener): () => void {
  watching.add(listener);
  return () => { watching.delete(listener); };
}

/** @returns takes this one away, also when it is gone already */
export function showAlert(message: string, type: ToastType = 'success', timeout?: number | null, opts: ToastOptions = {}): () => void {
  const text = opts.detail === undefined ? message : `${message}. ${opts.detail}`;
  watching.forEach((told) => told(text, type, opts.urgent ?? isUrgent(type)));
  const id = ++seq;
  entries = [{ ...opts, id, message, type, removing: false }, ...entries];
  entries.filter((e) => !e.removing).slice(MAX_SHOWN).forEach((e) => dismiss(e.id));
  draw();
  const ms = timeout ?? (opts.action ? ACTION_MS : TOAST_MS);
  if (ms > 0) setTimeout(() => dismiss(id), ms);
  return () => dismiss(id);
}

/** Takes every toast away at once, without the slide-out — a test's toasts would otherwise stand in the next test's page. */
export function clearAlerts(): void {
  entries = [];
  if (host !== null) draw();
}
