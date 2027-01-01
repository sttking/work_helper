import { useId } from 'react';
import type { HTMLAttributes, MouseEvent, ReactNode } from 'react';
import { Button, ButtonLink } from './Button';
import { cx } from './cx';

export interface StartGuideAction {
  label: ReactNode;
  /** An address makes it an `<a>`; otherwise it is a button that calls `onClick`. */
  href?: string;
  onClick?: () => void;
  /** The first step's action is the primary one; a second way in is `dark`. */
  variant?: 'primary' | 'dark';
}

export interface StartGuideStep {
  title: ReactNode;
  desc?: ReactNode;
  /** Already in place — the number turns green. */
  done?: boolean;
  /** Can only be done after an earlier step — nothing to press yet, the description dims. */
  later?: boolean;
  /** What is in place now (badges, a short hint), under the description. */
  state?: ReactNode;
  /** A step done in another place of the screen. */
  link?: { href: string; label: ReactNode; onClick?: (ev: MouseEvent<HTMLAnchorElement>) => void };
  action?: StartGuideAction;
}

interface Props extends Omit<HTMLAttributes<HTMLElement>, 'title'> {
  title: ReactNode;
  sub?: ReactNode;
  steps: StartGuideStep[];
  note?: ReactNode;
}

/**
 * Stands in for a list that is empty with no filter on — says "none yet" and how to make the first one in one card, so the
 * screen drops the filter row, the table head and its own create button while this shows. An empty result of a filter is not this.
 */
export function StartGuide({ title, sub, steps, note, className, ...rest }: Props) {
  const titleId = useId();
  return (
    <section className={cx('card start-guide', className)} aria-labelledby={titleId} {...rest}>
      <h3 className="start-guide__title" id={titleId}>{title}</h3>
      {sub !== undefined && <p className="start-guide__sub">{sub}</p>}
      <ol className="start-guide__steps">
        {steps.map((step, i) => (
          <li key={i} className={cx('start-guide__step', step.later && 'start-guide__step--later')}>
            <b className="start-guide__head">
              <span className={cx('start-guide__no', step.done && 'start-guide__no--done')}>{i + 1}</span>
              <span>{step.title}</span>
            </b>
            {step.desc !== undefined && <span className="start-guide__desc">{step.desc}</span>}
            {step.state !== undefined && <span className="start-guide__state">{step.state}</span>}
            {step.link && <a className="start-guide__link" href={step.link.href} onClick={step.link.onClick}>{step.link.label}</a>}
            {step.action && <StepAction {...step.action} />}
          </li>
        ))}
      </ol>
      {note !== undefined && <p className="start-guide__note">{note}</p>}
    </section>
  );
}

function StepAction({ label, href, onClick, variant = 'primary' }: StartGuideAction) {
  return href !== undefined
    ? <ButtonLink variant={variant} size="sm" className="start-guide__action" href={href} onClick={onClick}>{label}</ButtonLink>
    : <Button variant={variant} size="sm" className="start-guide__action" onClick={onClick}>{label}</Button>;
}
