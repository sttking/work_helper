// node --test quvi-agent/sandbox/remote-shim/test/remote.test.mjs — the image's js-test stage runs it (quvi-agent/Dockerfile).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createServer } from 'node:http';
import { mkdtempSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  askingLine,
  context,
  currentDirs,
  mark,
  outcome,
  parseScpArgs,
  parseSecretArgs,
  parseSshArgs,
  pullTarget,
  pushPath,
  splitRemote,
} from '../remote.mjs';

const REMOTE_MARK = /⟦remote ([0-9a-f]{8,64}) (auto|ask) (waiting|asking|running|done|failed|rejected|expired)⟧/;

test('ssh joins the words after the alias, as OpenSSH does', () => {
  assert.deepEqual(parseSshArgs(['web1', 'ls', '-la', '/var/log']), { alias: 'web1', command: 'ls -la /var/log' });
  assert.deepEqual(parseSshArgs(['web1', 'cat /etc/hosts | head']), { alias: 'web1', command: 'cat /etc/hosts | head' });
  assert.deepEqual(parseSshArgs(['web1']), { alias: 'web1', command: null });
});

test('ssh ignores the flags agents habitually pass', () => {
  assert.deepEqual(parseSshArgs(['-T', '-q', '-n', '-o', 'BatchMode=yes', '-oStrictHostKeyChecking=no', 'web1', 'uptime']), {
    alias: 'web1',
    command: 'uptime',
  });
  assert.deepEqual(parseSshArgs(['-qT', 'web1', 'uptime']), { alias: 'web1', command: 'uptime' });
  assert.deepEqual(parseSshArgs(['--', 'web1', '-x']), { alias: 'web1', command: '-x' });
  // A flag after the destination belongs to the command.
  assert.deepEqual(parseSshArgs(['web1', 'ls', '-t']), { alias: 'web1', command: 'ls -t' });
});

test('ssh refuses forwarding, a terminal and a user', () => {
  for (const argv of [['-L', '8080:db:5432', 'web1'], ['-L8080:db:5432', 'web1'], ['-R', '9:x:9', 'web1'], ['-D', '1080', 'web1'], ['-W', 'h:1', 'web1'], ['-J', 'jump', 'web1'], ['-t', 'web1', 'top'], ['-tt', 'web1']]) {
    const r = parseSshArgs(argv);
    assert.ok(r.error, argv.join(' '));
    assert.ok(r.error.startsWith('[remote] '), r.error);
  }
  assert.match(parseSshArgs(['root@web1', 'id']).error, /The server sets the account\. Call it without a user: 'ssh web1/);
  assert.match(parseSshArgs(['-l', 'root', 'web1', 'id']).error, /The server sets the account/);
  assert.match(parseSshArgs(['-p', '2222', 'web1']).error, /The server sets the port/);
  assert.match(parseSshArgs(['-x', 'web1']).error, /-x of ssh is not used here/);
  assert.equal(parseSshArgs([]).usage, true);
  assert.equal(parseSshArgs(['-T']).usage, true);
  assert.ok(parseSshArgs(['-o']).error);
});

test('ssh --secret names the slots the command reads, once each, before the alias', () => {
  assert.deepEqual(parseSshArgs(['--secret', 'API_KEY', 'web1', 'echo $API_KEY']), { alias: 'web1', command: 'echo $API_KEY', secrets: ['API_KEY'] });
  assert.deepEqual(parseSshArgs(['--secret=A,B_2', '--secret', 'A', '-T', 'web1', 'x']), { alias: 'web1', command: 'x', secrets: ['A', 'B_2'] });
  // After the alias it belongs to the command.
  assert.deepEqual(parseSshArgs(['web1', '--secret', 'A']), { alias: 'web1', command: '--secret A' });
  for (const argv of [['--secret', 'lower', 'web1', 'x'], ['--secret', 'A,', 'web1', 'x'], ['--secret=1X', 'web1', 'x']]) {
    assert.match(parseSshArgs(argv).error, /cannot be a secret slot's name/, argv.join(' '));
  }
  assert.match(parseSshArgs(['--secret']).error, /--secret is not followed by/);
});

test('secret: one name, the agent\'s words for the person, an optional prefix', () => {
  assert.deepEqual(parseSecretArgs(['API_KEY', '--about', ' 외부 API 키 ', '--starts-with', 'sk-']), { name: 'API_KEY', about: '외부 API 키', startsWith: 'sk-' });
  assert.deepEqual(parseSecretArgs(['--about=DB 비밀번호', 'DB_PASS']), { name: 'DB_PASS', about: 'DB 비밀번호' });
  assert.equal(parseSecretArgs([]).usage, true);
  assert.match(parseSecretArgs(['K']).error, /what the value is for with --about/);
  assert.match(parseSecretArgs(['k', '--about', 'x']).error, /'k' cannot be a secret slot's name/);
  assert.match(parseSecretArgs(['A', 'B', '--about', 'x']).error, /one secret slot at a time/);
  assert.match(parseSecretArgs(['A', '--about', 'a\nb']).error, /in one line/);
  assert.match(parseSecretArgs(['A', '--value', 'x']).error, /secret has no --value/);
  assert.match(parseSecretArgs(['A', '--about']).error, /--about is not followed by a value/);
});

test('scp reads one side as remote, the way OpenSSH does', () => {
  assert.deepEqual(splitRemote('web1:/var/log/app.log'), { alias: 'web1', path: '/var/log/app.log' });
  assert.deepEqual(splitRemote('web1:'), { alias: 'web1', path: '' });
  assert.equal(splitRemote('./a:b'), null);
  assert.equal(splitRemote('/tmp/x'), null);
  assert.equal(splitRemote(':x'), null);
  assert.deepEqual(splitRemote('root@web1:x'), { alias: 'web1', path: 'x', user: 'root' });
  assert.deepEqual(parseScpArgs(['web1:logs/app.log', '.']), { op: 'pull', alias: 'web1', path: 'logs/app.log', local: '.' });
  assert.deepEqual(parseScpArgs(['-p', '-q', '-o', 'BatchMode=yes', 'out.tar', 'web1:upload/']), { op: 'push', alias: 'web1', path: 'upload/', local: 'out.tar' });
});

test('scp refuses -r, two remotes, none, several files and a user', () => {
  assert.match(parseScpArgs(['-r', 'web1:dir', '.']).error, /fetched one file at a time/);
  assert.match(parseScpArgs(['-rp', 'web1:dir', '.']).error, /fetched one file at a time/);
  assert.match(parseScpArgs(['web1:a', 'web2:b']).error, /Only one side is remote/);
  assert.match(parseScpArgs(['a', 'b']).error, /with cp/);
  assert.match(parseScpArgs(['a', 'b', 'web1:']).error, /one file at a time/);
  assert.match(parseScpArgs(['root@web1:a', '.']).error, /The server sets the account/);
  assert.match(parseScpArgs(['web1:', '.']).error, /Give the path/);
  assert.match(parseScpArgs(['-P', '22', 'web1:a', '.']).error, /The server sets the port/);
  assert.equal(parseScpArgs(['web1:a']).usage, true);
});

test('where a file lands', () => {
  assert.equal(pullTarget('/tmp', 'logs/app.log', true), '/tmp/app.log');
  assert.equal(pullTarget('out/', 'logs/app.log', false), 'out/app.log');
  assert.equal(pullTarget('copy.log', 'logs/app.log', false), 'copy.log');
  assert.equal(pushPath('', '/w/out.tar'), 'out.tar');
  assert.equal(pushPath('upload/', 'out.tar'), 'upload/out.tar');
  assert.equal(pushPath('upload/x.tar', 'out.tar'), 'upload/x.tar');
});

test('the env decides: no remote server, an unknown alias, a known one', () => {
  assert.match(context({}, 'web1').error, /This conversation has no remote server.*EditRemoteServers/);
  // The door and the token are the container's; a turn with no remote server gives none, and that is the same answer.
  assert.match(context({ QUVI_REMOTE_URL: 'http://app', QUVI_REMOTE_TOKEN: 't' }, 'web1').error, /This conversation has no remote server/);
  assert.match(context({ QUVI_REMOTE_URL: 'http://app', QUVI_REMOTE_TOKEN: 't', QUVI_REMOTE_DIRS: '[]' }, 'web1').error, /This conversation has no remote server/);
  const env = {
    QUVI_REMOTE_URL: 'http://app/',
    QUVI_REMOTE_TOKEN: 't',
    QUVI_REMOTE_DIRS: JSON.stringify([{ alias: 'web1', host: 'acme-prod', dir: '/srv/app' }, { alias: 'box', host: 'box-1', dir: '~' }]),
  };
  const unknown = context(env, 'web2').error;
  assert.match(unknown, /There is no remote server 'web2'/);
  assert.match(unknown, /^ {2}web1 {2}acme-prod:\/srv\/app$/m);
  assert.match(unknown, /^ {2}box {2}box-1:~$/m);
  assert.doesNotMatch(unknown, /\((read|write)\)/);
  assert.equal(context(env, 'web1').ctx.url, 'http://app');
});

test('the door’s list is the one a command acts on; the env’s copy only when the door does not answer', async () => {
  const env = {
    QUVI_REMOTE_URL: 'http://app/',
    QUVI_REMOTE_TOKEN: 't',
    QUVI_REMOTE_DIRS: JSON.stringify([{ alias: 'web1', host: 'acme-prod', dir: '/srv/app' }]),
  };
  const asked = [];
  const answering = (body, status = 200) => async (url, init) => {
    asked.push([url, init.headers.Authorization]);
    return { ok: status === 200, json: async () => body };
  };
  // Attached during the turn: the command sees it although its env does not.
  const now = await currentDirs(env, answering({ dirs: [{ alias: 'web1', host: 'acme-prod', dir: '/srv/app' }, { alias: 'web2', host: 'acme-prod', dir: '/srv/b' }] }));
  assert.deepEqual(now.dirs.map((d) => d.alias), ['web1', 'web2']);
  assert.equal(now.url, 'http://app');
  assert.deepEqual(asked[0], ['http://app/remote/dirs', 'Bearer t']);
  // Taken off during the turn: none is left although the env still lists one.
  assert.equal(await currentDirs(env, answering({ dirs: [] })), null);
  // No door answer: the env's copy.
  assert.deepEqual((await currentDirs(env, answering({}, 503))).dirs.map((d) => d.alias), ['web1']);
  assert.deepEqual((await currentDirs(env, async () => { throw new Error('down'); })).dirs.map((d) => d.alias), ['web1']);
  // No door at all: nothing is asked.
  assert.equal(await currentDirs({}, async () => { throw new Error('asked'); }), null);
});

test('an answer becomes the command’s own output and status', () => {
  assert.deepEqual(outcome({ status: 'done', exitCode: 0, stdout: 'a\n', stderr: '' }), { stdout: 'a\n', stderr: '', exitCode: 0 });
  assert.equal(outcome({ status: 'done', exitCode: 3, stdout: '', stderr: 'x' }).exitCode, 3);
  assert.equal(outcome({ status: 'failed', exitCode: null, error: 'the link dropped' }).exitCode, 1);
  assert.match(outcome({ status: 'failed', exitCode: null, error: 'the link dropped' }).stderr, /\[remote\] the link dropped/);
  assert.match(outcome({ status: 'done', exitCode: 0, stdout: 'x', stderr: 'w', cut: 1234 }).stderr, /^w\n\[remote\] The output was long, so 1234 bytes were cut/);
  assert.deepEqual(outcome({ status: 'rejected', reason: '운영 중이라 안 돼요' }), { stdout: '', stderr: '[remote] The person refused: 운영 중이라 안 돼요\n', exitCode: 255 });
  assert.equal(outcome({ status: 'rejected', reason: null }).stderr, '[remote] The person refused: (no reason given)\n');
  assert.equal(outcome({ status: 'expired' }).exitCode, 255);
  assert.equal(askingLine({ verdict: 'ask', reasons: [{ part: 'rm', why: '파일을 지워요' }, { part: '>', why: '파일에 써요' }] }), '[remote] Waiting for approval in the app — 파일을 지워요 · 파일에 써요');
  assert.match(mark('0123abcd', 'auto', 'done'), REMOTE_MARK);
  assert.equal(mark('0123abcd', undefined, 'asking'), '⟦remote 0123abcd ask asking⟧');
});

// ---------------------------------------------------------------- the commands against a fake app server

const SHIM = fileURLToPath(new URL('..', import.meta.url));

/** An app server whose calls go through the given statuses, one per poll. */
// The door's list (`GET /remote/dirs`) answers `dirs.now` — the env's list unless a test changes it — and is not a call.
function fakeApp(script, dirs = { now: [{ alias: 'web1', host: 'acme-prod', dir: '/srv/app' }] }) {
  const seen = [];
  const server = createServer(async (req, res) => {
    let body = '';
    for await (const c of req) body += c;
    if (req.method === 'GET' && req.url === '/remote/dirs') {
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ dirs: dirs.now, words: dirs.words }));
      return;
    }
    seen.push({ method: req.method, url: req.url, auth: req.headers.authorization, body: body ? JSON.parse(body) : null });
    const reply = script(req, seen);
    res.writeHead(reply.status ?? 200, { 'content-type': 'application/json' });
    res.end(typeof reply.body === 'string' ? reply.body : JSON.stringify(reply.body));
  });
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve({ server, seen, url: `http://127.0.0.1:${server.address().port}` })));
}

function run(cmd, args, env, { stdin = '', cwd } = {}) {
  return new Promise((resolve) => {
    const child = spawn(process.execPath, ['--no-warnings', join(SHIM, cmd), ...args], { env: { PATH: process.env.PATH, ...env }, cwd, stdio: ['pipe', 'pipe', 'pipe'] });
    let stdout = '';
    let stderr = '';
    child.stdout.on('data', (d) => (stdout += d));
    child.stderr.on('data', (d) => (stderr += d));
    child.stdin.end(stdin);
    child.on('exit', (code) => resolve({ code, stdout, stderr }));
  });
}

const dirsEnv = (url) => ({
  QUVI_REMOTE_URL: url,
  QUVI_REMOTE_TOKEN: 'conversation-token',
  QUVI_REMOTE_DIRS: JSON.stringify([{ alias: 'web1', host: 'acme-prod', dir: '/srv/app' }]),
});

test('ssh: asked, approved, the output and exit status come back, and the mark ends stderr', async () => {
  const states = [
    { id: 'abcdef01', status: 'asking', judgement: { verdict: 'ask', reasons: [{ part: 'rm', why: '파일을 지워요' }] } },
    { id: 'abcdef01', status: 'asking', judgement: { verdict: 'ask', reasons: [{ part: 'rm', why: '파일을 지워요' }] } },
    { id: 'abcdef01', status: 'done', judgement: { verdict: 'ask', reasons: [] }, exitCode: 7, stdout: 'removed\n', stderr: 'warn\n' },
  ];
  let n = 0;
  const app = await fakeApp(() => ({ body: states[Math.min(n++, states.length - 1)] }));
  try {
    const r = await run('ssh.mjs', ['-T', 'web1', 'rm', '-f', 'x'], dirsEnv(app.url));
    assert.equal(r.code, 7);
    assert.equal(r.stdout, 'removed\n');
    const lines = r.stderr.trimEnd().split('\n');
    assert.equal(lines.filter((l) => l.includes('Waiting for approval in the app')).length, 1);
    assert.equal(lines.at(-1), '⟦remote abcdef01 ask done⟧');
    assert.deepEqual(app.seen[0], { method: 'POST', url: '/remote/exec', auth: 'Bearer conversation-token', body: { alias: 'web1', command: 'rm -f x' } });
    assert.equal(app.seen[1].url, '/remote/calls/abcdef01');
  } finally {
    app.server.close();
  }
});

test('ssh: the command on stdin; a refusal before a call; a person’s refusal; a token that does not carry them', async () => {
  let reply = { body: { id: 'abcdef02', status: 'done', judgement: { verdict: 'auto', reasons: [] }, exitCode: 0, stdout: 'ok\n' } };
  const app = await fakeApp(() => reply);
  try {
    let r = await run('ssh.mjs', ['web1'], dirsEnv(app.url), { stdin: 'df -h\n' });
    assert.equal(r.code, 0);
    assert.equal(app.seen.at(-1).body.command, 'df -h');
    assert.equal(r.stderr, '⟦remote abcdef02 auto done⟧\n');

    reply = { status: 409, body: { ok: false, refused: '사람의 앱이 연결돼 있지 않아요.' } };
    r = await run('ssh.mjs', ['web1', 'ls'], dirsEnv(app.url));
    assert.equal(r.code, 255);
    assert.equal(r.stderr, '[remote] 사람의 앱이 연결돼 있지 않아요.\n');

    reply = { body: { id: 'abcdef03', status: 'rejected', judgement: { verdict: 'ask', reasons: [] }, reason: '' } };
    r = await run('ssh.mjs', ['web1', 'reboot'], dirsEnv(app.url));
    assert.equal(r.code, 255);
    assert.equal(r.stderr, '[remote] The person refused: (no reason given)\n⟦remote abcdef03 ask rejected⟧\n');

    reply = { status: 401, body: 'token expired' };
    r = await run('ssh.mjs', ['web1', 'ls'], dirsEnv(app.url));
    assert.equal(r.code, 255);
    assert.match(r.stderr, /^\[remote\] This conversation's token does not work for remote servers/);

    r = await run('ssh.mjs', ['web2', 'ls'], dirsEnv(app.url));
    assert.equal(r.code, 255);
    assert.match(r.stderr, /There is no remote server 'web2'/);

    r = await run('ssh.mjs', ['web1', 'ls'], {});
    assert.match(r.stderr, /This conversation has no remote server/);

    r = await run('ssh.mjs', ['web1', 'ls'], { ...dirsEnv('http://127.0.0.1:1') });
    assert.equal(r.code, 255);
    assert.match(r.stderr, /^\[remote\] The server could not be reached/);
  } finally {
    app.server.close();
  }
});

test('ssh --secret sends the names with the command; secret asks and prints what the app server says', async () => {
  const reply = { body: { id: 'abcdef06', status: 'done', judgement: { verdict: 'ask', reasons: [] }, exitCode: 0, stdout: 'key=***API_KEY***\n' } };
  const app = await fakeApp(() => reply);
  try {
    let r = await run('ssh.mjs', ['--secret', 'API_KEY', 'web1', 'echo key=$API_KEY'], dirsEnv(app.url));
    assert.equal(r.code, 0, r.stderr);
    assert.deepEqual(app.seen.at(-1).body, { alias: 'web1', command: 'echo key=$API_KEY', secrets: ['API_KEY'] });
    assert.equal(r.stdout, 'key=***API_KEY***\n');

    const states = [
      { id: 'abcdef07', status: 'asking', judgement: { verdict: 'ask', reasons: [] } },
      { id: 'abcdef07', status: 'done', judgement: { verdict: 'ask', reasons: [] }, stdout: '사람이 비밀값 칸 API_KEY에 값을 넣었어요 (40자).\n' },
    ];
    let n = 0;
    const app2 = await fakeApp(() => ({ body: states[Math.min(n++, states.length - 1)] }));
    try {
      r = await run('secret.mjs', ['API_KEY', '--about', '외부 API 키', '--starts-with', 'sk-'], dirsEnv(app2.url));
      assert.equal(r.code, 0, r.stderr);
      assert.deepEqual(app2.seen[0], { method: 'POST', url: '/remote/secret', auth: 'Bearer conversation-token', body: { name: 'API_KEY', about: '외부 API 키', startsWith: 'sk-' } });
      assert.match(r.stdout, /API_KEY에 값을 넣었어요/);
      assert.match(r.stderr, /enter the secret API_KEY in the desktop app's window/);
      assert.equal(r.stderr.trimEnd().split('\n').at(-1), '⟦remote abcdef07 ask done⟧');
    } finally {
      app2.server.close();
    }

    r = await run('secret.mjs', ['API_KEY', '--about', 'x'], {});
    assert.equal(r.code, 255);
    assert.match(r.stderr, /This conversation has no remote server/);
  } finally {
    app.server.close();
  }
});

test('ssh: a directory attached or taken off while the turn runs is what the next command sees', async () => {
  const dirs = { now: [{ alias: 'web1', host: 'acme-prod', dir: '/srv/app' }, { alias: 'web2', host: 'acme-prod', dir: '/srv/b' }] };
  const app = await fakeApp(() => ({ body: { id: 'abcdef09', status: 'done', judgement: { verdict: 'auto', reasons: [] }, exitCode: 0, stdout: 'ok\n' } }), dirs);
  try {
    // The env, from when the command started, has web1 only.
    let r = await run('ssh.mjs', ['web2', 'ls'], dirsEnv(app.url));
    assert.equal(r.code, 0, r.stderr);
    assert.deepEqual(app.seen.at(-1).body, { alias: 'web2', command: 'ls' });
    r = await run('ssh.mjs', [], dirsEnv(app.url));
    assert.match(r.stderr, /^ {2}web2 {2}acme-prod:\/srv\/b$/m);

    dirs.now = [];
    const calls = app.seen.length;
    r = await run('ssh.mjs', ['web1', 'ls'], dirsEnv(app.url));
    assert.equal(r.code, 255);
    assert.match(r.stderr, /This conversation has no remote server/);
    assert.equal(app.seen.length, calls, 'no call for a directory taken off');
  } finally {
    app.server.close();
  }
});

test('the commands say their sentences in the words the door gives, and in English what it does not give', async () => {
  const words = { 'shim.unknownAlias': "'{alias}' 라는 원격 서버가 없어요.", 'shim.list': '이 대화의 원격 서버:', 'shim.noTerminal': '대화형 터미널(-t)은 없어요.\n명령을 넘겨요.' };
  const app = await fakeApp(() => ({ status: 503, body: 'down' }), { now: [{ alias: 'web1', host: 'acme-prod', dir: '/srv/app' }], words });
  try {
    let r = await run('ssh.mjs', ['web2', 'ls'], dirsEnv(app.url));
    assert.equal(r.stderr, "[remote] 'web2' 라는 원격 서버가 없어요.\n[remote] 이 대화의 원격 서버:\n  web1  acme-prod:/srv/app\n");
    // Wrong use, which no call follows, is said in them too.
    r = await run('ssh.mjs', ['-t', 'web1'], dirsEnv(app.url));
    assert.equal(r.stderr, '[remote] 대화형 터미널(-t)은 없어요.\n[remote] 명령을 넘겨요.\n');
    r = await run('ssh.mjs', ['-N', 'web1'], dirsEnv(app.url));
    assert.equal(r.stderr, '[remote] There is no connection without a command (-N).\n');
  } finally {
    app.server.close();
  }
});

test('scp: a pull writes the file into a directory under its name; a push sends the bytes', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'scp-'));
  let reply = { body: { id: 'abcdef04', status: 'done', judgement: { verdict: 'auto', reasons: [] }, exitCode: 0, contentBase64: Buffer.from('hello\n').toString('base64') } };
  const app = await fakeApp(() => reply);
  try {
    mkdirSync(join(dir, 'in'));
    let r = await run('scp.mjs', ['web1:logs/app.log', join(dir, 'in')], dirsEnv(app.url));
    assert.equal(r.code, 0, r.stderr);
    assert.equal(readFileSync(join(dir, 'in', 'app.log'), 'utf8'), 'hello\n');
    assert.deepEqual(app.seen.at(-1).body, { alias: 'web1', path: 'logs/app.log' });
    assert.equal(app.seen.at(-1).url, '/remote/pull');

    writeFileSync(join(dir, 'out.txt'), 'bytes');
    reply = { body: { id: 'abcdef05', status: 'done', judgement: { verdict: 'ask', reasons: [] }, exitCode: 0 } };
    r = await run('scp.mjs', [join(dir, 'out.txt'), 'web1:upload/'], dirsEnv(app.url));
    assert.equal(r.code, 0, r.stderr);
    assert.deepEqual(app.seen.at(-1).body, { alias: 'web1', path: 'upload/out.txt', contentBase64: Buffer.from('bytes').toString('base64') });
    assert.equal(r.stderr, '⟦remote abcdef05 ask done⟧\n');

    const calls = app.seen.length;
    r = await run('scp.mjs', [join(dir, 'missing'), 'web1:x'], dirsEnv(app.url));
    assert.equal(r.code, 255);
    assert.equal(app.seen.length, calls);
  } finally {
    app.server.close();
  }
});
