import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { Modal } from '../../components/Modal';
import { t } from '../../i18n';
import { useChoices } from '../../screen/choices';
import { PHONE } from '../../shell/workPane';
import { universeName } from '../../universe';
import { FixedModel, MenuItem, modelChoices, ModelPicker, type ModelProps } from './ModelPicker';
import { orchestratorChoices, orchestratorName, OrchestratorPicker, type OrchestratorProps } from './OrchestratorPicker';
import { universeChoices, UniversePicker, type UniverseProps } from './UniversePicker';

interface Props {
  /** Only a conversation not opened yet picks its Universe. */
  universe?: UniverseProps;
  orchestrator?: OrchestratorProps;
  model: ModelProps;
  disabled?: boolean;
}

const phone = () => (typeof window.matchMedia === 'function' ? window.matchMedia(PHONE) : undefined);
const onPhoneChange = (changed: () => void) => {
  const query = phone();
  query?.addEventListener?.('change', changed);
  return () => query?.removeEventListener?.('change', changed);
};

/**
 * What answers, picked beside the send button: a chip for each choice on a wide screen. A phone's button row has room for the
 * name of one, so there it is one button that names the model — the Effort Preset when there is no model or agent to pick —
 * and opens every choice as a sheet.
 */
export function AnswerPicker(props: Props) {
  const onPhone = useSyncExternalStore(onPhoneChange, () => phone()?.matches ?? false);
  if (onPhone) return <AnswerSheet {...props} />;
  const { universe, orchestrator, model, disabled } = props;
  return (
    <>
      {universe && <UniversePicker {...universe} disabled={disabled} />}
      {orchestrator && <OrchestratorPicker {...orchestrator} disabled={disabled} />}
      <ModelPicker {...model} disabled={disabled} />
    </>
  );
}

function AnswerSheet({ universe, orchestrator, model, disabled }: Props) {
  const [open, setOpen] = useState(false);
  // A turn that starts meanwhile (another device, a trigger) closes the sheet for good, not only while it runs.
  useEffect(() => { if (disabled) setOpen(false); }, [disabled]);

  const { answers, withEffort, effortLabel, pickModels, fixedModel, groups } = modelChoices(model);
  const universes = universe && universeChoices(universe);
  const orchestrators = orchestrator && orchestratorChoices(orchestrator);
  const button = useRef<HTMLButtonElement>(null);
  useChoices(button, [universes, orchestrators, ...groups]);
  const runs = orchestrator?.value ?? model.orchestrator ?? 'native';
  // Nothing else on the sheet names an agent that cannot be changed, so the button goes on naming it.
  const effortOnly = !pickModels && !orchestrators && runs === 'native';
  const label = effortOnly ? effortLabel : withEffort(answers ?? orchestratorName(runs));
  const where = universes ? universeName(universe.value) : null;
  return (
    <>
      <button ref={button} type="button" data-choices="" className="question-model-btn question-model-btn--sheet" data-testid="answer-chip" aria-haspopup="dialog"
        aria-expanded={open} disabled={disabled} aria-label={t('chat.input.answer.label', { value: where ? `${where} · ${label}` : label })}
        onClick={() => setOpen(true)}>
        {where && <span className="question-model-btn__where" translate="no">{where}</span>}
        <span className="question-model-btn__label" translate="no">{label}</span>
      </button>
      <Modal open={open && !disabled} onClose={() => setOpen(false)} title={t('chat.input.answer.title')} sheet data-testid="answer-sheet">
        {[universes, orchestrators, ...groups].map((group) => group && (
          <div key={group.key} className="answer-sheet__group" role="menu" aria-label={group.heading}>
            <div className="ctx-menu-heading">{group.heading}</div>
            {group.items.map((item) => <MenuItem key={item.key} item={{ ...item, run: () => { setOpen(false); item.run(); } }} />)}
          </div>
        ))}
        {fixedModel && <FixedModel name={fixedModel} />}
      </Modal>
    </>
  );
}
