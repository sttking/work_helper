// The MCP Event screen's tests' stand-in for web_quvi's page and REST: the screen's markup cut out of the app's index.html, the
// console's side of the port (fake-host) answering the tools core/mcp-event-api.js calls in the shapes the server gives — a
// ReadQuFeed area's body inside the operator-tool envelope, the folders view, an EditQuFeed op's answer inside the person's decision.
// A test says what the condition list and the subscriptions are; everything is read again on each call, so a test may change them.
// Not a `*.test.mjs` — `node --test` does not run it by itself.
import { host } from './fake-host.mjs';
import { curationPage, screenMarkup } from './curation-page.mjs';
import { domUtils } from './query-guard-tools.mjs';

export { host };

const read = (view, body) => ({ success: true, data: { view, body } });
const decided = result => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result: { message: 'done', result } } });

/**
 * Puts the screen up at `address` and opens it once.
 *
 * @param spec `{ conditions(), subscriptions(), recipients(), folders(), ops: { name(values, id, area) } }` — `conditions()` is the
 *             eventConditions area's value (`{ approvalRequired, sources, defaultSourceId, conditions }`); what is not given is empty
 */
export async function mcpEventsPage(spec = {}, address = '/admin/mcp-events') {
    const doc = await curationPage(screenMarkup('mcp-events-content'), address);
    // 앱에서는 화면 고르기(core/screens.js)가 뿌리를 세운다.
    doc.getElementById('mcp-events-content').hidden = false;
    globalThis.DOMUtils = domUtils();
    globalThis.ConfirmDialog = { discard: () => Promise.resolve(true), show: () => Promise.resolve(true) };
    host.tools.ReadQuFeed = (a) => {
        if (a.area === 'eventConditions' && a.view === 'folders') return read('folders', { folders: spec.folders ? spec.folders() : [] });
        if (a.area === 'eventConditions') {
            return read('eventConditions', { value: { savedSql: [], ...(spec.conditions ? spec.conditions() : { conditions: [] }) } });
        }
        if (a.area === 'eventSubscriptions') {
            return read('eventSubscriptions', { value: { subscriptions: spec.subscriptions ? spec.subscriptions() : [],
                recipients: spec.recipients ? spec.recipients() : [], conditions: [] } });
        }
        return { success: true, data: { areas: [] } };
    };
    host.tools.EditQuFeed = (a) => {
        const op = (spec.ops || {})[a.op];
        return decided(op ? op(a.values || {}, a.id, a.area) : null);
    };
    host.tools.ReadResources = () => ({ success: true, data: { body: { value: { users: [] } } } });
    const { McpEvents } = await import('../admin/operations/mcp-events.js');
    McpEvents.mount();
    await McpEvents.open();
    await host.settle();
    return { doc, McpEvents };
}

/** Waits for the screen's tool calls to end. */
export const settle = () => host.settle();
