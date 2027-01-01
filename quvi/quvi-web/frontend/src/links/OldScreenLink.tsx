import { useEffect, useState } from 'react';
import { me as fetchMe } from '../people/api';
import { Loading } from '../components/Loading';
import { t } from '../i18n';
import { navigate } from '../shell/router';
import { createSession } from '../session/api';
import { LinkUnavailable, type LinkReason } from './LinkUnavailable';

/** The operator screens and the reporter's VOC list of web_quvi, held by notification mails and bookmarks. */
export const OLD_SCREEN_PATH = /^\/(admin(\/[A-Za-z0-9._-]+)*|semantic-layer|voc)\/?$/;

const SL_ANY = ['SL_EDITOR', 'SL_APPROVER', 'SL_MAINTAINER'] as const;
const GATE_SL_AUDIT = ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN', ...SL_ANY, 'AUDITOR'] as const;
const GATE_UNIVERSE = ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN'] as const;
const GATE_SYSTEM = ['SYSTEM_ADMIN'] as const;
const GATE_RESOURCES_VERSION = ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN', 'ACCESS_ADMIN', 'AUDITOR'] as const;

/** Old web_quvi paths that now live in the Admin app (/app/admin) and the roles that may open each screen. */
const ADMIN_APP_GATES: Record<string, readonly string[]> = {
  '/admin/semantic-layer': GATE_SL_AUDIT,
  '/semantic-layer': GATE_SL_AUDIT,
  '/admin/analysis-evidence': GATE_SL_AUDIT,
  '/admin/versions': GATE_SL_AUDIT,
  '/admin/trace': GATE_SL_AUDIT,
  // The Slow Log tab reads the JVM-wide log ring, so it keeps its own narrower gate under the Trace line.
  '/admin/trace/slow-log': GATE_SYSTEM,
  '/admin/agent': GATE_SL_AUDIT,
  '/admin/eval': GATE_SL_AUDIT,
  '/admin/suggestions': GATE_SL_AUDIT,
  '/admin/universes': GATE_UNIVERSE,
  '/admin/db-sources': GATE_SYSTEM,
  '/admin/mcp-servers': GATE_UNIVERSE,
  '/admin/mcp-gateway': GATE_UNIVERSE,
  '/admin/query-guard': GATE_UNIVERSE,
  '/admin/pipelines': GATE_SYSTEM,
  '/admin/resources-versions': GATE_RESOURCES_VERSION,
  '/admin/mcp-events': GATE_UNIVERSE,
  '/admin/license': GATE_SYSTEM,
  '/admin/api-keys': GATE_SYSTEM,
};

/**
 * `/app/admin#<path><search>` when the old address is one of the Admin app's screens or an address under one (a Trace
 * workflow, a Version) and the person holds a gate role for it; otherwise null. The deepest matching screen decides.
 */
export function adminAppTarget(pathname: string, search: string, roles: readonly string[] | undefined): string | null {
  const path = pathname.replace(/\/$/, '');
  const screen = Object.keys(ADMIN_APP_GATES)
    .filter((p) => path === p || path.startsWith(`${p}/`))
    .sort((a, b) => b.length - a.length)[0];
  if (!screen || !roles || roles.length === 0) return null;
  // The Admin app draws the Semantic Layer screen only at its /admin address; any other opens the app's first screen.
  const inApp = path === '/semantic-layer' ? '/admin/semantic-layer' : path;
  return ADMIN_APP_GATES[screen].some((r) => roles.includes(r)) ? `/app/admin#${inApp}${search}` : null;
}

/** What the opened address was, as the first message tells the agent; a path no message is made for is told as it is. */
export function firstMessageFor(pathname: string): string {
  const path = pathname.replace(/\/$/, '');
  if (path === '/admin/inbox') return t('oldScreenLink.inboxList');
  const inbox = /^\/admin\/inbox\/(\d+)$/.exec(path);
  if (inbox) return t('oldScreenLink.inbox', { id: inbox[1] });
  // The mail's `#detections` is not kept through a sign-in, so the screen's address alone says it.
  if (path === '/admin/prospector') return t('oldScreenLink.detections');
  if (path === '/voc') return t('oldScreenLink.voc');
  return t('oldScreenLink.other', { path });
}

/**
 * An old operator screen's address opened in the address bar. Paths that live in the Admin app redirect to
 * `/app/admin#<path>` when the person holds a gate role for that screen (QAP-C4); every other old address opens
 * a new conversation whose first message says what was opened.
 */
export function OldScreenLink() {
  const [reason, setReason] = useState<LinkReason | null>(null);

  useEffect(() => {
    let live = true;
    const { pathname, search } = window.location;
    fetchMe()
      .then((m) => (Array.isArray(m.roles) ? m.roles : undefined), () => undefined)
      .then((roles) => {
        if (!live) return;
        const target = adminAppTarget(pathname, search, roles);
        if (target) {
          navigate(target, true);
          return;
        }
        return createSession(firstMessageFor(pathname)).then(
          (created) => { if (live) navigate(`/session/${encodeURIComponent(created.id)}`, true); },
          () => { if (live) setReason('failed'); },
        );
      });
    return () => { live = false; };
  }, []);

  return reason === null ? <Loading /> : <LinkUnavailable reason={reason} />;
}
