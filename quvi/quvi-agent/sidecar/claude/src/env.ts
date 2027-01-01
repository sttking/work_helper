// The environment the Claude CLI runs on. It is built from a list of names, never from whatever the sidecar was started
// with: a person's quvi token or a provider key that happens to sit in the starting environment must not reach the
// model's side. The one credential that goes in is the lease the adapter handed over — a configuration directory or a
// long-lived token — and the relay's turn token goes in as the relay server's header, not as an environment value.

/** Names the CLI needs to run and to reach its provider. Nothing here is a key of ours. */
const ALLOWED = new Set([
  'PATH',
  'HOME',
  'LANG',
  'LC_ALL',
  'TZ',
  'TMPDIR',
  'HTTPS_PROXY',
  'HTTP_PROXY',
  'NO_PROXY',
  'https_proxy',
  'http_proxy',
  'no_proxy',
  'NODE_EXTRA_CA_CERTS',
  'SSL_CERT_FILE',
  // The lease.
  'CLAUDE_CONFIG_DIR',
  'CLAUDE_CODE_OAUTH_TOKEN',
]);

/** What the starting environment carries that is a provider key — named so the log can say it was left out. */
const KEY_PATTERN = /(^|_)(API_KEY|AUTH_TOKEN|SECRET|PASSWORD)$|^ANTHROPIC_|^OPENAI_|^GEMINI_|^GOOGLE_API|^OPENROUTER_/;

/**
 * The names the container was given for the work done in its shell — the package mirror, the person's sandbox profile, the
 * remote-call door — as the agent that made the container lists them. The CLI's shell sees only what the CLI is given.
 */
const SHELL_NAMES = 'QUVI_SHELL_ENV';
/**
 * The same kind of list, set by the image: the names of its own variables that its commands read. A deployment that puts its
 * tools on this image says here what they need; an apart name, because the agent's list replaces the image's value of its own.
 */
const IMAGE_SHELL_NAMES = 'QUVI_IMAGE_SHELL_ENV';
/** Where the image's own proxy listens; set by the image that carries it. */
const NET_PROXY = 'QUVI_NET_PROXY';
/** The model provider's proxy, which the image's own asks first; set by the agent that knows an image may carry one. */
const NET_UPSTREAM = 'QUVI_NET_UPSTREAM';
/** The program the image puts in front of every command of the CLI's shell; set by the image that carries it. */
const COMMAND_PREFIX = 'QUVI_COMMAND_PREFIX';
/** Never taken from that list: whose account the CLI speaks with, and which provider it speaks to, is the lease's alone. */
const LEASES = /^(ANTHROPIC|CLAUDE|OPENAI|CODEX)_/i;

export function sdkEnv(base: NodeJS.ProcessEnv): Record<string, string> {
  const out: Record<string, string> = {};
  const listed = [SHELL_NAMES, IMAGE_SHELL_NAMES].flatMap((list) => (base[list] ?? '').split(','));
  const shell = new Set(listed.map((name) => name.trim()).filter((name) => name !== '' && !LEASES.test(name)));
  for (const [name, value] of Object.entries(base)) {
    if (value != null && (ALLOWED.has(name) || shell.has(name))) out[name] = value;
  }
  const prefix = base[COMMAND_PREFIX];
  if (prefix) out.CLAUDE_CODE_SHELL_PREFIX = prefix;
  const proxy = base[NET_PROXY];
  if (proxy && base[NET_UPSTREAM]) {
    // The provider's proxy carries the provider alone. The local one asks it first and sends the rest the way any sandbox's goes.
    for (const name of ['HTTPS_PROXY', 'HTTP_PROXY', 'https_proxy', 'http_proxy']) out[name] = proxy;
  }
  return out;
}

/**
 * The environment the daemon starts on. The daemon builds the CLI's from its own with `sdkEnv` again, so it keeps the lists
 * themselves — without them the second pass drops everything they name.
 */
export function daemonEnv(base: NodeJS.ProcessEnv): Record<string, string> {
  const out = sdkEnv(base);
  for (const [name, value] of Object.entries(base)) {
    const own =
      name.startsWith('QUVI_SIDECAR_') || ['QUVI_CLAUDE_BIN', SHELL_NAMES, IMAGE_SHELL_NAMES, COMMAND_PREFIX].includes(name);
    if (value != null && own) out[name] = value;
  }
  return out;
}

/** The names in `base` that look like keys and are not passed on — names only, for a log line. */
export function leftOut(base: NodeJS.ProcessEnv): string[] {
  return Object.keys(base)
    .filter((name) => !ALLOWED.has(name) && KEY_PATTERN.test(name))
    .sort();
}
