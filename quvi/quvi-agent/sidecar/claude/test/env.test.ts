// The Claude CLI's environment is a list of names: a credential-shaped name is left out and reported, and the lease's names pass.
import { expect, test } from 'vitest';
import { daemonEnv, leftOut, sdkEnv } from '../src/env.js';

test('the names the CLI needs pass, and a token-shaped name does not', () => {
  const env = sdkEnv({
    PATH: '/usr/bin',
    HOME: '/tmp',
    CLAUDE_CONFIG_DIR: '/tmp/.claude',
    SOME_SERVICE_TOKEN: 'should-not-pass',
    ANTHROPIC_API_KEY: 'sk-ant-should-not-pass',
  });
  expect(env).toEqual({ PATH: '/usr/bin', HOME: '/tmp', CLAUDE_CONFIG_DIR: '/tmp/.claude' });
  expect(leftOut({ SOME_SERVICE_API_KEY: 'x', ANTHROPIC_API_KEY: 'y', PATH: 'h' })).toEqual(['ANTHROPIC_API_KEY', 'SOME_SERVICE_API_KEY']);
});

test('what the container was given for its shell passes by the list it came with, and never names an account', () => {
  const env = sdkEnv({
    PATH: '/usr/bin',
    QUVI_SHELL_ENV: 'GOPROXY,QUVI_REMOTE_TOKEN,ANTHROPIC_BASE_URL,CLAUDE_CONFIG_DIR_X,NOT_SET',
    GOPROXY: 'http://mirror/go',
    QUVI_REMOTE_TOKEN: 'conversation',
    ANTHROPIC_BASE_URL: 'http://elsewhere',
    CLAUDE_CONFIG_DIR_X: 'x',
    UNLISTED: 'y',
  });
  expect(env).toEqual({ PATH: '/usr/bin', GOPROXY: 'http://mirror/go', QUVI_REMOTE_TOKEN: 'conversation' });
});

test('what the image says is for its shell passes beside the list the agent gave, and never names an account', () => {
  const env = sdkEnv({
    PATH: '/usr/bin',
    QUVI_SHELL_ENV: 'GOPROXY',
    GOPROXY: 'http://mirror/go',
    QUVI_IMAGE_SHELL_ENV: 'TOOL_HOST,ANTHROPIC_BASE_URL',
    TOOL_HOST: 'tools.example',
    ANTHROPIC_BASE_URL: 'http://elsewhere',
    UNLISTED: 'y',
  });
  expect(env).toEqual({ PATH: '/usr/bin', GOPROXY: 'http://mirror/go', TOOL_HOST: 'tools.example' });
});

test('the local proxy is used only where the image carries one and the agent names what is behind it', () => {
  const given = { HTTPS_PROXY: 'http://provider:3128' };
  const both = sdkEnv({ ...given, QUVI_NET_PROXY: 'http://127.0.0.1:18480', QUVI_NET_UPSTREAM: 'http://provider:3128' });
  expect(both.HTTPS_PROXY).toBe('http://127.0.0.1:18480');
  expect(both.http_proxy).toBe('http://127.0.0.1:18480');
  expect(sdkEnv({ ...given, QUVI_NET_PROXY: 'http://127.0.0.1:18480' })).toEqual(given);
  expect(sdkEnv({ ...given, QUVI_NET_UPSTREAM: 'http://provider:3128' })).toEqual(given);
});

test('the program the image puts before every shell command reaches the CLI through both passes, and only the image names it', () => {
  const env = sdkEnv(daemonEnv({ PATH: '/usr/bin', QUVI_COMMAND_PREFIX: '/usr/local/bin/quring-command' }));
  expect(env).toEqual({ PATH: '/usr/bin', CLAUDE_CODE_SHELL_PREFIX: '/usr/local/bin/quring-command' });
  expect(sdkEnv({ CLAUDE_CODE_SHELL_PREFIX: '/work/other', QUVI_SHELL_ENV: 'CLAUDE_CODE_SHELL_PREFIX' })).toEqual({});
});
