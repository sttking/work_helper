import { Alert } from '../components/Alert';
import { Button } from '../components/Button';
import { ChangeTable, StoredValues } from '../components/ChangeTable';
import { t } from '../i18n';
import type { CardView } from './api';

/**
 * What a card that carries a secret field or issues a secret shows before the person presses: what Apply does, what changes, the
 * warning, and a row per secret field. Every value is drawn as text. A secret's value is never here — a field shows only whether
 * it is filled and how long it is.
 */

const DELETING_OPS: readonly unknown[] = ['delete', 'dropObject'];

/** Whether Apply removes something — the button is the danger colour then. */
export const deletes = (view: CardView): boolean => DELETING_OPS.includes(view.card.arguments?.op);

export const secretFieldsOf = (view: CardView): string[] => view.secretFields ?? [];

export const secretNameOf = (view: CardView, field: string): string => view.secretNames?.[field] ?? field;

interface Props {
  view: CardView;
  /** Secret field → the length of what the person typed; absent while it is not filled. */
  entered: Record<string, number>;
  onEnter: (field: string) => void;
  /** Nothing more to press — the entering buttons close with the card. */
  locked: boolean;
}

export function CardBody({ view, entered, onEnter, locked }: Props) {
  const fields = secretFieldsOf(view);
  const changes = view.changes ?? [];
  return (
    <>
      {view.lead && <p className="secret-card__lead">{view.lead}</p>}
      {(view.says ?? []).map((line, i) => <p key={i} className="secret-card__says">{line}</p>)}
      <ChangeTable changes={changes} />
      {view.warning && <Alert tone="warning" compact>{view.warning}</Alert>}
      {fields.length > 0 && (
        <ul className="secret-card__list">
          {fields.map((f) => (
            <li key={f} data-secret-field={f}>
              <span className="secret-card__muted">{secretNameOf(view, f)}</span>{' '}
              <span>{entered[f] !== undefined ? t('secretCard.secret.entered', { n: entered[f] }) : t('secretCard.secret.needed')}</span>{' '}
              <Button variant="secondary" size="xs" disabled={locked} onClick={() => onEnter(f)}>
                {t(entered[f] !== undefined ? 'secretCard.secret.reenter' : 'secretCard.secret.enter')}
              </Button>
            </li>
          ))}
        </ul>
      )}
      <StoredValues tool={view.card.tool} changes={changes} />
    </>
  );
}
