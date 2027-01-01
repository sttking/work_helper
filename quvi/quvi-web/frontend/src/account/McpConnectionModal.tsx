import { useEffect, useState } from 'react';
import { productId } from '../branding';
import { Alert } from '../components/Alert';
import { Button } from '../components/Button';
import { CodeCopy } from '../components/CodeCopy';
import { InfoTip, InfoTipHead } from '../components/InfoTip';
import { LoadFailed, Loading } from '../components/Loading';
import { Modal } from '../components/Modal';
import { Segmented } from '../components/Segmented';
import { SettingsField, SettingsFields } from '../components/SettingsField';
import { t, type StringKey } from '../i18n';
import * as api from '../settings/api';

// 밖의 AI 도구(MCP client)를 quring 이 토큰을 내는 서버에 붙일 주소·설정 JSON 과 연결 가이드(web_quvi 의 MCP 연결 창). 주소는 발급자가 토큰을 내는
// 주소 그대로 서버가 준다 — 브라우저 주소창에서 만들지 않는다: VPN·내부 주소로 들어온 사람의 주소창은 밖의 client 가 닿는 주소가 아니다.

const k = (name: string) => `settings.mcpConnection.${name}` as StringKey;

type ClientId = 'cc' | 'codex' | 'claude' | 'cursor' | 'vscode' | 'other';
const CLIENTS: ClientId[] = ['cc', 'codex', 'claude', 'cursor', 'vscode', 'other'];

// VS Code 는 맨 위 key 가 `servers` 다 — 나머지 client 는 `mcpServers`.
function configOf(url: string, rootKey = 'mcpServers'): string {
  return JSON.stringify({ [rootKey]: { [productId()]: { type: 'http', url } } }, null, 2);
}

export function McpConnectionModal({ onClose }: { onClose: () => void }) {
  const [surfaces, setSurfaces] = useState<api.McpSurface[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [picked, setPicked] = useState(0);
  const [guide, setGuide] = useState(false);

  useEffect(() => {
    api.mcpConnection().then((r) => setSurfaces(r.surfaces), () => setFailed(true));
  }, []);

  const surface = surfaces?.[Math.min(picked, surfaces.length - 1)];
  const none = surfaces !== null && surfaces.length === 0;
  return (
    <Modal open onClose={onClose} title={t(guide ? 'settings.mcpConnection.guide.title' : 'settings.mcpConnection.title')}
      size="lg" scroll data-testid="settings-mcp-connection"
      footerLeft={guide ? <Button variant="dark" size="sm" data-testid="mcp-guide-back" onClick={() => setGuide(false)}>{t('settings.mcpConnection.guide.back')}</Button> : undefined}
      footer={<Button variant="primary" size="sm" onClick={onClose}>{t('part.close')}</Button>}>
      {surfaces === null && !failed && <Loading />}
      {failed && <LoadFailed detail={t('settings.error.other')} />}
      {none && <p className="mcp-connection__muted" data-testid="mcp-surfaces-none">{t('settings.mcpConnection.none')}</p>}
      {surface && surfaces && (guide
        ? <Guide url={surface.url} reachable={surface.reachableFromInternet} />
        : <Details surfaces={surfaces} picked={picked} onPick={setPicked} surface={surface} onGuide={() => setGuide(true)} />)}
    </Modal>
  );
}

function Details({ surfaces, picked, onPick, surface, onGuide }: {
  surfaces: api.McpSurface[]; picked: number; onPick: (i: number) => void; surface: api.McpSurface; onGuide: () => void;
}) {
  return (
    <div className="mcp-connection" data-testid="mcp-connection-details">
      <p className="mcp-connection__lead">
        {t('settings.mcpConnection.guide.entry')}{' '}
        <Button variant="secondary" size="sm" data-testid="mcp-guide-open" onClick={onGuide}>{t('settings.mcpConnection.guide.open')}</Button>
      </p>
      {surfaces.length > 1 && (
        <SettingsFields>
          <SettingsField label={t('settings.mcpConnection.surface')} fill control={(
            <Segmented wrap value={String(picked)} onChange={(v) => onPick(Number(v))} aria-label={t('settings.mcpConnection.surface')}
              options={surfaces.map((_s, i) => ({ value: String(i), label: `${t('settings.mcpConnection.surface.added')} ${i + 1}`, testId: `mcp-surface-${i}` }))} />
          )} />
        </SettingsFields>
      )}
      <h3 className="mcp-connection__title">{t('settings.mcpConnection.url')}</h3>
      <CodeCopy>{surface.url}</CodeCopy>
      <InfoTipHead><h3 className="mcp-connection__title">{t('settings.mcpConnection.config')}</h3>
        <InfoTip text={t('settings.mcpConnection.config.desc')} /></InfoTipHead>
      <CodeCopy lang="json">{configOf(surface.url)}</CodeCopy>
    </div>
  );
}

function Guide({ url, reachable }: { url: string; reachable: boolean }) {
  const [client, setClient] = useState<ClientId>('cc');
  const faq = [1, 2, 3, 4, 5];
  return (
    <div className="mcp-guide" data-testid="mcp-guide">
      <section>
        <h3 className="mcp-guide__title">{t('settings.mcpConnection.guide.what.title')}</h3>
        <p>{t('settings.mcpConnection.guide.what.body')}</p>
      </section>
      <section>
        <h3 className="mcp-guide__title">{t('settings.mcpConnection.guide.key.title')}</h3>
        <p>{t('settings.mcpConnection.guide.key.body')}</p>
        <p className="mcp-connection__muted">{t('settings.mcpConnection.guide.key.note')}</p>
      </section>
      <section>
        <h3 className="mcp-guide__title">{t('settings.mcpConnection.guide.flow.title')}</h3>
        <ol className="mcp-guide__steps">
          {[1, 2, 3, 4].map((n) => (
            <li key={n}><b>{t(k(`guide.flow.${n}`))}</b> {t(k(`guide.flow.${n}.desc`))}</li>
          ))}
        </ol>
      </section>
      <section>
        <h3 className="mcp-guide__title">{t('settings.mcpConnection.guide.clients.title')}</h3>
        <Segmented wrap value={client} onChange={setClient} aria-label={t('settings.mcpConnection.guide.clients.title')}
          options={CLIENTS.map((c) => ({ value: c, label: t(k(`guide.client.${c}`)), testId: `mcp-client-${c}` }))} />
        <ClientPanel client={client} url={url} reachable={reachable} />
      </section>
      <section>
        <h3 className="mcp-guide__title">{t('settings.mcpConnection.guide.after.title')}</h3>
        <ul className="mcp-guide__list">
          {[1, 2, 3, 4].map((n) => <li key={n}>{t(k(`guide.after.${n}`))}</li>)}
        </ul>
      </section>
      <section>
        <h3 className="mcp-guide__title">{t('settings.mcpConnection.guide.faq.title')}</h3>
        {faq.map((n) => (
          <details key={n} className="mcp-guide__faq">
            <summary>{t(k(`guide.faq${n}.q`))}</summary>
            <p>{t(k(`guide.faq${n}.a`))}</p>
          </details>
        ))}
      </section>
    </div>
  );
}

function ClientPanel({ client, url, reachable }: { client: ClientId; url: string; reachable: boolean }) {
  if (client === 'other') {
    return (
      <div className="mcp-guide__panel" data-testid="mcp-panel-other">
        <p>{t('settings.mcpConnection.guide.other.intro')}</p>
        <ul className="mcp-guide__list">
          <li>{t('settings.mcpConnection.guide.other.check1')}</li>
          <li>{t('settings.mcpConnection.guide.other.check2')}</li>
        </ul>
        <ol className="mcp-guide__steps">
          <li>{t('settings.mcpConnection.guide.other.step1')}</li>
          <li>{t('settings.mcpConnection.guide.other.step2')}</li>
        </ol>
        <Alert tone="warning">{t('settings.mcpConnection.guide.other.warn')}</Alert>
      </div>
    );
  }
  // 어느 걸음에 옮겨 적을 것이 서는가 — 명령(Claude Code·Codex)·주소(Claude 앱)·설정 JSON(Cursor·VS Code).
  const code: Record<Exclude<ClientId, 'other'>, { step: number; text: string; lang?: string }> = {
    cc: { step: 1, text: `claude mcp add --transport http ${productId()} ${url}` },
    codex: { step: 1, text: `codex mcp add ${productId()} --url ${url}` },
    claude: { step: 2, text: url },
    cursor: { step: 2, text: configOf(url), lang: 'json' },
    vscode: { step: 2, text: configOf(url, 'servers'), lang: 'json' },
  };
  const at = code[client];
  return (
    <div className="mcp-guide__panel" data-testid={`mcp-panel-${client}`}>
      {client === 'claude' && !reachable && (
        <Alert tone="warning" data-testid="mcp-unreachable">{t('settings.mcpConnection.guide.claude.unreachable')}</Alert>
      )}
      <p><b>{t('settings.mcpConnection.guide.need')}</b> {t(k(`guide.${client}.need`))}</p>
      <ol className="mcp-guide__steps">
        {[1, 2, 3, 4].map((n) => (
          <li key={n}>
            {t(k(`guide.${client}.step${n}`))}
            {at.step === n && <CodeCopy lang={at.lang}>{at.text}</CodeCopy>}
          </li>
        ))}
      </ol>
      <p><b>{t('settings.mcpConnection.guide.try')}</b> {t(k(`guide.${client}.try`))}</p>
    </div>
  );
}
