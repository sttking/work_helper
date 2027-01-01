import { createPortal } from 'react-dom';
import { t } from '../../i18n';
import { useChoices } from '../../screen/choices';
import type { Orchestrator } from '../api';
import { MenuItem, useChipMenu, type Item, type ItemGroup } from './ModelPicker';

export interface OrchestratorProps {
  /** What the deployment can stand now. Under two there is nothing to choose and the chip does not stand. */
  available: Orchestrator[];
  /** What runs the conversation: in a new one the deployment's default until the person picks another. */
  value: Orchestrator;
  /** The deployment's default, marked in the menu. */
  fallback?: Orchestrator;
  onChoose: (orchestrator: Orchestrator) => void;
  disabled?: boolean;
}

/** What a person reads for an orchestrator — Claude Code and Codex are product names, the self-run loop is quring's own. */
export function orchestratorName(orchestrator: Orchestrator): string {
  return orchestrator === 'claude' ? 'Claude Code' : orchestrator === 'codex' ? 'Codex' : t('chat.input.orchestrator.native');
}

/** The orchestrators to pick from, or null when there is nothing to choose. */
export function orchestratorChoices({ available, value, fallback, onChoose }: OrchestratorProps): ItemGroup | null {
  if (available.length < 2) return null;
  const items: Item[] = available.map((o) => ({
    key: `orchestrator-${o}`, testId: `orchestrator-item-${o}`, title: orchestratorName(o),
    hint: o === fallback ? t('chat.input.orchestrator.default') : undefined, checked: o === value,
    run: () => onChoose(o),
  }));
  return { key: 'orchestrator', heading: t('chat.input.orchestrator.heading'), items };
}

/**
 * What runs the conversation (AGH-C16) — a chip beside the model chip, drawn the same way, in a new conversation and in an open
 * one between its turns.
 */
export function OrchestratorPicker(props: OrchestratorProps) {
  const { button, menu, open, toggle, close, style } = useChipMenu();
  const group = orchestratorChoices(props);
  useChoices(button, [group]);
  if (group === null) return null;

  return (
    <>
      <button ref={button} type="button" className="question-model-btn" data-choices="" data-testid="orchestrator-chip" aria-haspopup="menu"
        aria-expanded={open} disabled={props.disabled} title={t('chat.input.orchestrator.tip')}
        aria-label={t('chat.input.orchestrator.label')} onClick={toggle}>
        <span className="question-model-btn__label" translate="no">{orchestratorName(props.value)}</span>
        <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"
          strokeLinejoin="round" aria-hidden="true"><polyline points="6 15 12 9 18 15" /></svg>
      </button>
      {open && createPortal(
        <div ref={menu} className="ctx-menu question-model-menu" role="menu" aria-label={t('chat.input.orchestrator.label')}
          data-testid="orchestrator-menu" style={style}>
          <div className="ctx-menu-heading">{group.heading}</div>
          {group.items.map((item) => <MenuItem key={item.key} item={{ ...item, run: () => { close(); item.run(); } }} />)}
        </div>,
        document.body,
      )}
    </>
  );
}
