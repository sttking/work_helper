import { useEffect, useId, useState, type KeyboardEvent } from 'react';
import { Alert } from '../components/Alert';
import { AppIcon } from '../components/AppIcon';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { CodeEditor } from '../components/CodeEditor';
import { confirmDialog } from '../components/ConfirmDialog';
import { EmptyState } from '../components/EmptyState';
import { FormGroup } from '../components/FormGroup';
import { Icon } from '../components/Icon';
import { InfoTip } from '../components/InfoTip';
import { LinkButton } from '../components/LinkButton';
import { LoadFailed, Loading } from '../components/Loading';
import { useTopLoading } from '../components/topLoading';
import { Menu } from '../components/Menu';
import { Modal } from '../components/Modal';
import { Segmented } from '../components/Segmented';
import { cx } from '../components/cx';
import { showAlert } from '../components/Toast';
import { t, type StringKey } from '../i18n';
import * as api from './api';
import { hostOf, urlMismatch, modelNameMismatch } from './llmUrl';

// web_quvi 운영 설정 LLM 탭을 quring 의 층에 맞춰 옮겼다: 배포가 공급자와 그 모델을 여럿 등록하고 기본 모델 하나를 정한다(version
// 칸은 없다 — Semantic Layer version 이 LLM 을 고르지 않는다). 연결 시험·주소 꼴 경고는 web_quvi 그대로다.

function reason(e: unknown, other: StringKey = 'settings.error.other'): string {
  if (e instanceof api.LlmSettingsError && e.code === 'setting.invalidValue' && e.detail) return e.detail;
  const code = e instanceof Error && 'code' in e ? String((e as { code: unknown }).code) : '';
  return code === 'auth.forbidden' ? t('settings.error.forbidden') : t(other);
}

export function LlmPanel() {
  const [admin, setAdmin] = useState<api.LlmAdmin | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [editingProvider, setEditingProvider] = useState<api.LlmProvider | 'new' | null>(null);
  const [editingModel, setEditingModel] = useState<{ provider: api.LlmProvider; model?: api.LlmModel } | null>(null);
  const group = useId();
  useEffect(() => {
    api.getLlm().then(setAdmin, (e: unknown) => setError(reason(e, 'settings.error.load')));
  }, []);

  async function act(run: () => Promise<api.LlmAdmin>, done?: StringKey): Promise<boolean> {
    try {
      setAdmin(await run());
      if (done) showAlert(t(done), 'success');
      return true;
    } catch (e) {
      showAlert(reason(e), 'error');
      return false;
    }
  }

  async function removeProvider(p: api.LlmProvider) {
    if (!await confirmDialog(t('settings.llm.provider.delete.confirm', { name: p.name }), { danger: true })) return;
    await act(() => api.deleteLlmProvider(p.id), 'settings.llm.saved');
  }
  async function removeModel(m: api.LlmModel) {
    if (!await confirmDialog(t('settings.llm.model.delete.confirm', { name: m.name }), { danger: true })) return;
    await act(() => api.deleteLlmModel(m.id), 'settings.llm.saved');
  }

  async function makeDefault(m: api.LlmModel) {
    if (!await confirmDialog(t('settings.llm.default.confirm', { name: m.name }),
      { title: t('settings.llm.default.change'), confirmLabel: t('settings.llm.default.confirm.yes') })) return;
    await act(() => api.setDefaultLlmModel(m.id), 'settings.llm.saved');
  }

  useTopLoading(admin === null && !error, Boolean(error));
  if (error) return <LoadFailed detail={error} />;
  if (admin === null) return <Loading />;
  const noModels = admin.providers.every((p) => p.models.length === 0);
  const empty = admin.providers.length === 0;
  const standing = admin.providers.flatMap((p) => p.models).find((m) => m.id === admin.defaultModelId);
  return (
    <>
      {empty && (
        <Card soft>
          <EmptyState>
            <p data-testid="llm-no-model">{t('settings.llm.noModel')}</p>
            <Button variant="primary" size="sm" onClick={() => setEditingProvider('new')} data-testid="llm-provider-add">{t('settings.llm.provider.add')}</Button>
          </EmptyState>
        </Card>
      )}
      {!empty && noModels && <Alert tone="warning" compact data-testid="llm-no-model">{t('settings.llm.noModel')}</Alert>}
      {standing && (
        <div className="st-default" data-testid="llm-default">
          <span className="st-default__icon" aria-hidden="true"><Icon name="sparkle" /></span>
          <div className="st-default__text">
            <span className="st-default__label">{t('settings.llm.default.now')}</span>
            <strong className="st-default__name">{standing.name}</strong>
            <span className="st-default__desc">{t('settings.llm.default.desc')}</span>
          </div>
        </div>
      )}
      {!empty && (
        <>
          <div className="st-stack" role="radiogroup" aria-label={t('settings.llm.default.pick')} onKeyDown={moveBetweenRadios}>
            {admin.providers.map((p) => (
              <Card key={p.id} soft flush className="st-provider" data-testid="llm-provider">
                <div className="st-provider__head">
                  <AppIcon name={p.name} size="md" />
                  <div className="st-provider__text">
                    <h2 className="st-name">{p.name}</h2>
                    <span className="st-meta" translate="no" title={[p.modelType, p.url].filter(Boolean).join(' · ')} data-testid="llm-provider-host">
                      {p.url ? hostOf(p.url) : p.modelType}
                    </span>
                  </div>
                  <CredentialsMark modelType={p.modelType} credentials={p.credentials} />
                  <Menu size="xs" items={[
                    { label: t('settings.llm.edit'), onSelect: () => setEditingProvider(p), testId: 'llm-provider-edit' },
                    { label: t('part.delete'), danger: true, onSelect: () => void removeProvider(p), testId: 'llm-provider-delete' },
                  ]} />
                </div>
                {p.models.length === 0 && <p className="st-meta st-provider__empty">{t('settings.llm.model.empty')}</p>}
                {p.models.map((m) => {
                  const on = admin.defaultModelId === m.id;
                  return (
                    <div key={m.id} className={cx('st-model', on && 'st-model--on')} data-testid="llm-model">
                      <label className="st-model__pick">
                        <input type="radio" className="st-model__input" name={group} value={m.id} checked={on} onChange={() => void makeDefault(m)}
                          data-testid="llm-model-pick" />
                        <span className="st-model__mark" aria-hidden="true"><Icon name="check" /></span>
                        <span className="st-model__text">
                          <span className="st-name">{m.name}</span>
                          {m.modelName !== m.name && <span className="st-meta" translate="no">{m.modelName}</span>}
                        </span>
                        {on && <span className="st-model__default" data-testid="llm-model-default">{t('settings.llm.model.default')}</span>}
                      </label>
                      <Menu size="xs" items={[
                        { label: t('settings.llm.edit'), onSelect: () => setEditingModel({ provider: p, model: m }), testId: 'llm-model-edit' },
                        { label: t('part.delete'), danger: true, onSelect: () => void removeModel(m), testId: 'llm-model-delete' },
                      ]} />
                    </div>
                  );
                })}
                <Button variant="ghost" size="sm" className="st-provider__add" onClick={() => setEditingModel({ provider: p })} data-testid="llm-model-add">
                  <Icon name="plus" />{t('settings.llm.model.add')}
                </Button>
              </Card>
            ))}
          </div>
          <Button variant="dashed" size="lg" full onClick={() => setEditingProvider('new')} data-testid="llm-provider-add">
            <Icon name="plus" />{t('settings.llm.provider.add')}
          </Button>
        </>
      )}
      {editingProvider && (
        <ProviderModal provider={editingProvider === 'new' ? null : editingProvider} modelTypes={admin.modelTypes}
          onClose={() => setEditingProvider(null)}
          onSave={async (body) => {
            const ok = await act(() => (editingProvider === 'new' ? api.createLlmProvider(body) : api.saveLlmProvider(editingProvider.id, body)),
              'settings.llm.saved');
            if (ok) setEditingProvider(null);
          }} />
      )}
      {editingModel && (
        <ModelModal provider={editingModel.provider} model={editingModel.model} onClose={() => setEditingModel(null)}
          onSave={async (body) => {
            const ok = await act(() => (editingModel.model ? api.saveLlmModel(editingModel.model.id, body)
              : api.createLlmModel({ ...body, providerId: editingModel.provider.id })), 'settings.llm.saved');
            if (ok) setEditingModel(null);
          }} />
      )}
    </>
  );
}

// An arrow on a radio would pick the next one, and picking asks first: arrows only move, Space picks.
function moveBetweenRadios(ev: KeyboardEvent<HTMLElement>) {
  if (!(ev.target instanceof HTMLInputElement) || ev.target.type !== 'radio') return;
  const step = ev.key === 'ArrowDown' || ev.key === 'ArrowRight' ? 1 : ev.key === 'ArrowUp' || ev.key === 'ArrowLeft' ? -1 : 0;
  if (step === 0) return;
  ev.preventDefault();
  const radios = [...ev.currentTarget.querySelectorAll<HTMLInputElement>('input[type="radio"]')];
  radios[(radios.indexOf(ev.target) + step + radios.length) % radios.length].focus();
}

const STORED: Record<string, StringKey> = {
  api_key: 'settings.llm.credentials.stored.apiKey',
  service_account: 'settings.llm.credentials.stored.serviceAccount',
  entra_id: 'settings.llm.credentials.stored.entraId',
  aws_sigv4: 'settings.llm.credentials.stored.awsSigv4',
  adc: 'settings.llm.credentials.stored.adc',
};

/** 저장된 자격이 무엇인지만 — 값은 이 화면에 다시 오지 않는다. */
function CredentialsMark({ modelType, credentials }: { modelType: string; credentials: api.LlmCredentials }) {
  const type = (credentials.type ?? 'api_key').toLowerCase();
  const none = !credentials.stored || type === 'none';
  // 서버는 종류를 적지 않은 자격을 api_key 로 알린다. vertex 는 종류 없이 서비스 계정을 받으므로 API 키라고 말할 수 없다.
  const unsaid = modelType.startsWith('vertex') && type === 'api_key';
  const words = none ? t('settings.llm.credentials.noKey')
    : unsaid ? t('settings.llm.credentials.stored.unsaid')
    : STORED[type] ? t(STORED[type]) : t('settings.llm.credentials.stored', { type: credentials.type ?? '' });
  const headers = credentials.headers ?? [];
  return (
    <span className={cx('st-key', !none && 'st-key--stored')} data-testid="llm-credentials" data-tooltip={headers.join(', ') || undefined}>
      <Icon name="key" />
      <span>{words}{headers.length > 0 && ` · ${t('settings.llm.credentials.headers', { count: headers.length })}`}</span>
    </span>
  );
}

type CredentialsMode = 'keep' | 'none' | 'apiKey' | 'entry';

function ProviderModal({ provider, modelTypes, onClose, onSave }: {
  provider: api.LlmProvider | null; modelTypes: string[]; onClose: () => void; onSave: (body: api.LlmProviderSave) => Promise<void>;
}) {
  const [name, setName] = useState(provider?.name ?? '');
  const [modelType, setModelType] = useState(provider?.modelType ?? modelTypes[0] ?? 'vllm');
  const [url, setUrl] = useState(provider?.url ?? '');
  const [mode, setMode] = useState<CredentialsMode>(provider ? 'keep' : 'apiKey');
  const [apiKey, setApiKey] = useState('');
  const [entry, setEntry] = useState('{\n  "type": "api_key",\n  "api_key": ""\n}');
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const mismatch = urlMismatch(modelType, url);

  async function submit() {
    let credentials: api.LlmCredentialsEntry | undefined;
    if (mode === 'none') credentials = null;
    if (mode === 'apiKey') credentials = apiKey.trim() === '' ? null : { api_key: apiKey.trim() };
    if (mode === 'entry') {
      try {
        const parsed: unknown = JSON.parse(entry);
        if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('not an object');
        credentials = parsed as Record<string, unknown>;
      } catch {
        setMessage(t('settings.llm.credentials.entry.invalid'));
        return;
      }
    }
    setBusy(true);
    try {
      await onSave({ name, modelType, url: url.trim() || undefined, ...(mode === 'keep' ? {} : { credentials }) });
    } finally {
      setBusy(false);
    }
  }

  const modes: { value: CredentialsMode; label: string }[] = [
    ...(provider?.credentials.stored ? [{ value: 'keep' as const, label: t('settings.llm.credentials.keep') }] : []),
    { value: 'apiKey', label: t('settings.llm.credentials.apiKey') },
    { value: 'entry', label: t('settings.llm.credentials.entry') },
    { value: 'none', label: provider?.credentials.stored ? t('settings.llm.credentials.remove') : t('settings.llm.credentials.none') },
  ];
  return (
    <Modal open scroll size="lg" title={t(provider ? 'settings.llm.provider.edit' : 'settings.llm.provider.add')} onClose={onClose} message={message}
      footer={(
        <>
          <Button variant="dark" size="sm" onClick={onClose}>{t('part.cancel')}</Button>
          <Button variant="primary" size="sm" busy={busy} onClick={() => void submit()} data-testid="llm-provider-save">{t('part.save')}</Button>
        </>
      )}>
      <form className="form" noValidate onSubmit={(e) => { e.preventDefault(); void submit(); }}>
        <FormGroup label={t('settings.llm.provider.name')} htmlFor="llm-provider-name" required>
          <input id="llm-provider-name" maxLength={200} value={name} onChange={(e) => setName(e.target.value)} data-testid="llm-provider-name" />
        </FormGroup>
        <FormGroup label={t('settings.llm.modelType')} htmlFor="llm-provider-type" required>
          <select id="llm-provider-type" value={modelType} onChange={(e) => setModelType(e.target.value)} data-testid="llm-provider-type">
            {modelTypes.map((m) => <option key={m} value={m}>{m}</option>)}
          </select>
        </FormGroup>
        <FormGroup label={t('settings.llm.endpointUrl')} htmlFor="llm-provider-url" labelExtra={<InfoTip text={t('settings.llm.endpointUrl.hint')} />}
          error={mismatch ? (
            <>
              {t('settings.llm.urlForm.mismatch', { family: mismatch.family })} {t('settings.llm.urlForm.expected', { type: modelType, form: mismatch.suffix })}{' '}
              <LinkButton onClick={() => setUrl(mismatch.fixed)} data-testid="llm-url-fix">{t('settings.llm.urlForm.fix')}</LinkButton>
            </>
          ) : undefined}>
          <input id="llm-provider-url" maxLength={1000} value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://" translate="no" data-testid="llm-provider-url" />
        </FormGroup>
        <FormGroup label={t('settings.llm.credentials')} labelExtra={<InfoTip text={t('settings.llm.credentials.hint')} />}>
          <Segmented sm wrap value={mode} options={modes.map((m) => ({ ...m, testId: `llm-credentials-${m.value}` }))} onChange={(v) => setMode(v)} />
        </FormGroup>
        {mode === 'apiKey' && (
          <FormGroup label={t('settings.llm.credentials.apiKey')} htmlFor="llm-provider-key">
            <input id="llm-provider-key" type="password" autoComplete="off" value={apiKey} onChange={(e) => setApiKey(e.target.value)} data-testid="llm-provider-key" />
          </FormGroup>
        )}
        {mode === 'entry' && (
          <FormGroup label={t('settings.llm.credentials.entry')} labelExtra={<InfoTip text={t('settings.llm.credentials.entry.hint')} />}>
            <CodeEditor value={entry} onChange={setEntry} language="json" variant="field" height={180} ariaLabel={t('settings.llm.credentials.entry')} />
          </FormGroup>
        )}
        {provider?.credentials.stored && mode !== 'keep' && (
          <Alert tone="warning" compact>{t('settings.llm.credentials.replaces')}</Alert>
        )}
      </form>
    </Modal>
  );
}

/** Only what a model needs to answer. The call parameters are changed by talking with the agent, and a save here keeps them. */
function ModelModal({ provider, model, onClose, onSave }: {
  provider: api.LlmProvider; model?: api.LlmModel; onClose: () => void; onSave: (body: api.LlmModelSave) => Promise<void>;
}) {
  const [name, setName] = useState(model?.name ?? '');
  const [modelName, setModelName] = useState(model?.modelName ?? '');
  const [contextWindow, setContextWindow] = useState(model?.contextWindowTokens?.toString() ?? '');
  const [result, setResult] = useState<api.LlmTestResult | null>(null);
  const [testing, setTesting] = useState(false);
  const [busy, setBusy] = useState(false);
  const otherFamily = modelNameMismatch(provider.modelType, modelName);
  const number = (v: string) => (v.trim() === '' ? null : Number(v));
  // The lookup only says anything while the window is blank; the save is what refuses, so this stays a cue.
  const windowHint = contextWindow.trim() !== '' || !model?.windowFetch || model.windowFetch === 'fetched' ? undefined
    : t(model.windowFetch === 'failed' ? 'settings.llm.contextWindow.failed' : 'settings.llm.contextWindow.unsupported');

  async function test() {
    setTesting(true);
    setResult(null);
    try {
      setResult(await api.testLlm({ providerId: provider.id, modelType: provider.modelType, url: provider.url, modelName,
        maxTokens: model?.maxTokens ?? null }));
    } catch (e) {
      setResult({ ok: false, message: reason(e) });
    } finally {
      setTesting(false);
    }
  }
  async function submit() {
    setBusy(true);
    try {
      // The model is saved whole: a parameter left out is cleared, so what this window does not show is sent back as it was.
      await onSave({
        name: name.trim() || undefined, modelName, contextWindowTokens: number(contextWindow),
        maxTokens: model?.maxTokens ?? null, temperature: model?.temperature ?? null, topP: model?.topP ?? null,
        topK: model?.topK ?? null, thinkingBudget: model?.thinkingBudget ?? null, verbosity: model?.verbosity ?? null,
        effort: model?.effort ?? null, streaming: model?.streaming ?? null,
      });
    } finally {
      setBusy(false);
    }
  }

  const tested = result && (
    <span data-testid="llm-test-result">
      {result.ok ? t('settings.llm.test.passed') : t('settings.llm.testFailed')}
      {result.message ? ` — ${result.message}` : ''}
      {result.warning ? ` ${result.warning}` : ''}
    </span>
  );
  return (
    <Modal open scroll size="lg" title={t(model ? 'settings.llm.model.edit' : 'settings.llm.model.add')} onClose={onClose} message={tested}
      messageTone={!result?.ok ? 'error' : result.warning ? 'warning' : 'success'}
      footerLeft={<Button variant="secondary" size="sm" busy={testing} disabled={modelName.trim() === ''} onClick={() => void test()} data-testid="llm-test">{t('settings.llm.test')}</Button>}
      footer={(
        <>
          <Button variant="dark" size="sm" onClick={onClose}>{t('part.cancel')}</Button>
          <Button variant="primary" size="sm" busy={busy} onClick={() => void submit()} data-testid="llm-model-save">{t('part.save')}</Button>
        </>
      )}>
      <form className="form" noValidate onSubmit={(e) => { e.preventDefault(); void submit(); }}>
        <p className="st-meta st-note">{provider.name} · <span translate="no">{provider.modelType}</span></p>
        <FormGroup label={t('settings.llm.modelName')} htmlFor="llm-model-name" required labelExtra={<InfoTip text={t('settings.llm.modelName.hint')} />}
          error={otherFamily ? t('settings.llm.modelName.otherFamily', { family: otherFamily, type: provider.modelType }) : undefined}>
          <input id="llm-model-name" maxLength={200} value={modelName} translate="no" onChange={(e) => { setModelName(e.target.value); setResult(null); }} data-testid="llm-model-model-name" />
        </FormGroup>
        <FormGroup label={t('settings.llm.model.name')} htmlFor="llm-model-display" labelExtra={<InfoTip text={t('settings.llm.model.name.hint')} />}>
          <input id="llm-model-display" maxLength={200} value={name} placeholder={modelName} onChange={(e) => setName(e.target.value)} data-testid="llm-model-display" />
        </FormGroup>
        <FormGroup label={t('settings.llm.contextWindow')} htmlFor="llm-model-cw" labelExtra={<InfoTip text={t('settings.llm.contextWindow.hint')} />}
          hint={windowHint}>
          <input id="llm-model-cw" type="number" min={1} step={1} value={contextWindow} onChange={(e) => setContextWindow(e.target.value)} />
        </FormGroup>
      </form>
    </Modal>
  );
}
