// The options a Claude session opens with.

import { sdkEnv } from './env.js';
import { SHOWS_IMAGES } from './images.js';

export interface SessionConfig {
  conversationId: string;
  /** The session's id — Claude's own, which a resume names. */
  sessionId: string;
  relayUrl: string;
  model?: string;
  effort?: string;
  instructions?: string;
  cwd: string;
  /**
   * The quring tools the deployment or a Group turned off: Claude's own tools for the same work are not offered either. `view` among
   * them means no image is shown (`images.ts`).
   */
  toolsOff?: string[];
}

/** quring's tool → Claude Code's own tools that do the same work. A name that is not here has no counterpart. */
export const OWN_TOOLS: Readonly<Record<string, readonly string[]>> = {
  SearchWeb: ['WebSearch', 'WebFetch'],
  FetchWeb: ['WebFetch'],
  Bash: ['Bash', 'Monitor'],
  delegate: ['Agent', 'Workflow'],
};

export function ownToolsOff(toolsOff: string[] = []): string[] {
  return toolsOff.flatMap((name) => (Object.hasOwn(OWN_TOOLS, name) ? OWN_TOOLS[name] : []));
}

/** The only MCP server the session meets. Its address is fixed; the token is the turn's. */
export const RELAY_SERVER = 'relay';

/**
 * How long one call to the relay may take: the most a turn's token lives there (`RelaySettings.tokenLifetime`). A call stays
 * open until the person answers its confirmation card, and the relay is what ends it. Claude Code's own limit (60 seconds to a
 * first answer) would end it sooner: a write approved after that is done, and the model, told it failed, writes again.
 */
export const RELAY_CALL_MS = 60 * 60 * 1000;

export function mcpServers(relayUrl: string, token: string | undefined): Record<string, unknown> {
  if (token == null) return {};
  return { [RELAY_SERVER]: { type: 'http', url: relayUrl, timeout: RELAY_CALL_MS, headers: { Authorization: `Bearer ${token}` } } };
}

/**
 * Claude Code's own tools the session never has. The ones that reach the claude.ai account act on a login the conversation
 * only borrows and other people share, with no confirmation card and no audit.
 */
export const TOOLS_OFF = [
  // Plan mode sends every write to `canUseTool`, which refuses it, and nobody here approves a plan to leave the mode.
  'EnterPlanMode',
  'ExitPlanMode',
  // Makes and runs scheduled work in that account's cloud; quring's own triggers do this.
  'RemoteTrigger',
  // Saves a plugin to that account.
  'SavePlugin',
  // Send content to that account's projects.
  'SendToProject',
  'SendToProjectContext',
  // Notifies the terminal and the app of that account's owner, never quring's person.
  'PushNotification',
  // Ring only while this process runs, and a time that passes while it does not is lost. `WaitFor` and quring's triggers keep.
  'CronCreate',
  'CronDelete',
  'CronList',
  'ScheduleWakeup',
];

export const CLI_SWITCHES = {
  // `/loop` is told to use the tools above and stays offered without them; this takes the skill and the scheduler away too.
  CLAUDE_CODE_DISABLE_CRON: '1',
  // Newer models keep no plan unless told so. Of the two forms, `TodoWrite` gives the whole list each time, as a plan item is.
  CLAUDE_CODE_ENABLE_TODO_TOOLS: '1',
  CLAUDE_CODE_ENABLE_TASKS: '0',
};

/**
 * The session's options. The wall is the sandbox, so Claude's own approvals are off (`bypassPermissions`) — the write
 * confirmation, the audit and the person's token are the relay's. The session is strict: it meets the relay and nothing the
 * configuration directory registers.
 */
export function sessionOptions(
  cfg: SessionConfig,
  resume: boolean,
  env: NodeJS.ProcessEnv,
  hooks: { canUseTool: unknown; onElicitation: unknown; onToolResult?: unknown },
): Record<string, unknown> {
  const bin = env.QUVI_CLAUDE_BIN;
  return {
    cwd: cfg.cwd,
    ...(resume ? { resume: cfg.sessionId } : { sessionId: cfg.sessionId }),
    // The instructions go on the control channel, not the command line: they carry the person's Memory.
    // Never recorded: a recorded prompt is sent again on every resume, so instructions that changed would not reach Claude.
    systemPrompt: { type: 'preset', preset: 'claude_code', append: cfg.instructions ?? '', snapshot: false },
    // Every server that is not in-process becomes `--mcp-config <json>` on the CLI's command line, where the model's shell
    // reads it. The relay, with the turn's token, goes on the live session through the control channel instead.
    mcpServers: {},
    strictMcpConfig: true,
    // The model is always named: a resume without one restores the transcript's last model.
    model: cfg.model != null && cfg.model !== '' ? cfg.model : 'default',
    ...(cfg.effort != null && cfg.effort !== '' ? { effort: cfg.effort } : {}),
    permissionMode: 'bypassPermissions',
    allowDangerouslySkipPermissions: true,
    disallowedTools: [...TOOLS_OFF, ...ownToolsOff(cfg.toolsOff)],
    includePartialMessages: true,
    // Claude says when it takes each message: what is sent during a turn waits in its queue until the next tool boundary.
    extraArgs: { 'replay-user-messages': null },
    settingSources: ['project'],
    env: { ...sdkEnv(env), ...CLI_SWITCHES },
    canUseTool: hooks.canUseTool,
    onElicitation: hooks.onElicitation,
    ...(hooks.onToolResult != null
      ? { hooks: { PostToolUse: [{ matcher: SHOWS_IMAGES, hooks: [hooks.onToolResult], onFailure: 'block' }] } }
      : {}),
    ...(bin != null && bin !== '' ? { pathToClaudeCodeExecutable: bin } : {}),
  };
}
