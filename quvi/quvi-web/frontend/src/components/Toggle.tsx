import { cx } from './cx';

interface Props {
  checked: boolean;
  onChange: (checked: boolean) => void;
  /** Shown beside the switch; without it give `aria-label`, or point a `<label htmlFor>` at `id`. */
  label?: string;
  mini?: boolean;
  disabled?: boolean;
  id?: string;
  name?: string;
  'aria-label'?: string;
  className?: string;
}

/** On/off — every on/off is this, not a two-value select or a bare checkbox. A real checkbox inside a label, so it toggles natively. */
export function Toggle({ checked, onChange, label, mini, disabled, id, name, className, ...rest }: Props) {
  const control = (
    <>
      <input type="checkbox" role="switch" className="toggle__input" id={id} name={name} checked={checked} disabled={disabled}
        aria-label={rest['aria-label']} onChange={(e) => onChange(e.target.checked)} />
      <span className="toggle__track" />
      <span className="toggle__thumb" />
    </>
  );
  if (label == null) return <label className={cx('toggle__switch', className)}>{control}</label>;
  return (
    <label className={cx('toggle', mini && 'toggle--mini', className)}>
      <span className="toggle__label">{label}</span>
      <span className="toggle__switch">{control}</span>
    </label>
  );
}
