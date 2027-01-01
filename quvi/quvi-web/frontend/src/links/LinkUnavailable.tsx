import { ButtonLink } from '../components/Button';
import { EmptyState } from '../components/EmptyState';
import { t } from '../i18n';

export type LinkReason = 'refused' | 'gone' | 'unreachable' | 'failed';

const REASONS: readonly LinkReason[] = ['refused', 'gone', 'unreachable', 'failed'];

/** A reason in the address is drawn only when known — drawing the value itself would let any link put any text here. */
export function reasonOf(search: string): LinkReason {
  const reason = new URLSearchParams(search).get('reason');
  return REASONS.find((known) => known === reason) ?? 'failed';
}

/** The error ID in the address, drawn only when shaped like one (as the reason is). */
export function errorIdOf(search: string): string | null {
  return shapedId(new URLSearchParams(search).get('errorId'));
}

export function shapedId(id: string | null): string | null {
  return id !== null && /^[A-Za-z0-9._-]{1,64}$/.test(id) ? id : null;
}

/** Why a result file link did not open and what to do — the judgment was the server's, this only says it. */
export function LinkUnavailable({ reason, errorId = null }: { reason: LinkReason; errorId?: string | null }) {
  return (
    <EmptyState>
      <h2>{t('link.unavailable.title')}</h2>
      <p>{t(`link.unavailable.${reason}`)}</p>
      {errorId !== null && <p>{t('link.unavailable.errorId', { id: errorId })}</p>}
      <p>
        <ButtonLink variant="primary" size="sm" href="/">{t('link.unavailable.home')}</ButtonLink>
      </p>
    </EmptyState>
  );
}
