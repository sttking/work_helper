import { useSyncExternalStore } from 'react';
import firstFavicon from '@vendor/favicon.ico';

/** The product's name and look in this deployment (Settings, Name and look). An absent field is the product's own first value. */
export interface Branding {
  productName?: string;
  primaryColor?: string;
  onPrimaryColor?: string;
  logoLight?: string;
  logoDark?: string;
  mark?: string;
  favicon?: string;
}

const FIRST_NAME = 'QUVI';

const listeners = new Set<() => void>();
let current: Branding = baked();

// The server writes it into the first response, so the name and the colour are right before anything is asked (UX-I16).
function baked(): Branding {
  const content = document.querySelector<HTMLMetaElement>('meta[name="branding"]')?.content;
  try {
    return content ? (JSON.parse(content) as Branding) : {};
  } catch {
    return {};
  }
}

export function getBranding(): Branding {
  return current;
}

export function useBranding(): Branding {
  return useSyncExternalStore((listener) => {
    listeners.add(listener);
    return () => listeners.delete(listener);
  }, getBranding);
}

export function productName(): string {
  return current.productName ?? FIRST_NAME;
}

/** The product's name where only letters, digits and `-` go, such as the name an outside AI tool keeps the connection under. */
export function productId(): string {
  const id = productName().toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '');
  return id || 'data-agent';
}

export function brandingImage(name: string): string {
  return `/api/branding/images/${name}`;
}

/** Shows what was just saved in this tab; other tabs and people see it when their page loads. */
export function setBranding(next: Branding): void {
  current = next;
  apply();
  listeners.forEach((l) => l());
}

function apply(): void {
  const root = document.documentElement;
  if (current.primaryColor && current.onPrimaryColor) {
    root.dataset.brand = current.onPrimaryColor === '#ffffff' ? 'deep' : 'pale';
    root.style.setProperty('--brand', current.primaryColor);
    root.style.setProperty('--on-brand', current.onPrimaryColor);
  } else {
    delete root.dataset.brand;
    root.style.removeProperty('--brand');
    root.style.removeProperty('--on-brand');
  }
  let icon = document.head.querySelector<HTMLLinkElement>('link[rel="icon"]');
  if (!icon) {
    icon = document.createElement('link');
    icon.rel = 'icon';
    document.head.append(icon);
  }
  icon.href = current.favicon ? brandingImage(current.favicon) : firstFavicon;
}

apply();
