import { createPortal } from 'react-dom';
import { t } from '../../i18n';
import { useChoices } from '../../screen/choices';
import { universeName } from '../../universe';
import { MenuItem, useChipMenu, type Item, type ItemGroup } from './ModelPicker';

export interface UniverseProps {
  /** The person's Universes. Under two there is nothing to choose and the chip does not stand. */
  universes: number[];
  /** The one the conversation will stand in — the person's default until they pick another. */
  value: number;
  /** The person's default Universe, marked in the menu. */
  fallback?: number;
  onChoose: (universeId: number) => void;
  disabled?: boolean;
}

/** The person's Universes to pick from, or null when there is nothing to choose. */
export function universeChoices({ universes, value, fallback, onChoose }: UniverseProps): ItemGroup | null {
  if (universes.length < 2) return null;
  const items: Item[] = universes.map((u) => ({
    key: `universe-${u}`, testId: `universe-item-${u}`, title: universeName(u),
    hint: u === fallback ? t('chat.input.universe.default') : undefined, checked: u === value,
    run: () => onChoose(u),
  }));
  return { key: 'universe', heading: 'Universe', items };
}

/**
 * The new conversation's Universe (PID-I30) — a chip beside the model chip, drawn the same way. A conversation stands in one
 * Universe for good, so the choice exists only before it opens.
 */
export function UniversePicker(props: UniverseProps) {
  const { button, menu, open, toggle, close, style } = useChipMenu();
  const group = universeChoices(props);
  useChoices(button, [group]);
  if (group === null) return null;

  return (
    <>
      <button ref={button} type="button" className="question-model-btn" data-choices="" data-testid="universe-chip" aria-haspopup="menu" aria-expanded={open}
        disabled={props.disabled} title={t('chat.input.universe.tip')} aria-label={t('chat.input.universe.label')} onClick={toggle}>
        <span className="question-model-btn__label" translate="no">{universeName(props.value)}</span>
        <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"
          strokeLinejoin="round" aria-hidden="true"><polyline points="6 15 12 9 18 15" /></svg>
      </button>
      {open && createPortal(
        <div ref={menu} className="ctx-menu question-model-menu" role="menu" aria-label={t('chat.input.universe.label')}
          data-testid="universe-menu" style={style}>
          <div className="ctx-menu-heading">{group.heading}</div>
          {group.items.map((item) => <MenuItem key={item.key} item={{ ...item, run: () => { close(); item.run(); } }} />)}
        </div>,
        document.body,
      )}
    </>
  );
}
