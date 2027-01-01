// The SDK's `query` as the daemon loads it (QUVI_SIDECAR_QUERY_MODULE) for the tests that run the real Claude CLI in real
// processes: the CLI speaks to the model at QUVI_SIDECAR_TEST_MODEL instead of a provider.

import { query as real } from '@anthropic-ai/claude-agent-sdk';

const account = { ANTHROPIC_API_KEY: 'sk-ant-none', ANTHROPIC_BASE_URL: process.env.QUVI_SIDECAR_TEST_MODEL, IS_SANDBOX: '1' };

export const query = ({ prompt, options }) => real({ prompt, options: { ...options, env: { ...options.env, ...account } } });
