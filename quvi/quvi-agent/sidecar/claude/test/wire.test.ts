import { describe, expect, it } from 'vitest';
import { isBad, parseRequest } from '../src/wire.js';

describe('a request line', () => {
  it('is read with the fields it carries and the ones it does not know', () => {
    const r = parseRequest('{"op":"say","id":"r1","text":"hi","futureField":{"a":1}}');
    expect(isBad(r)).toBe(false);
    expect(r).toMatchObject({ op: 'say', id: 'r1', text: 'hi', futureField: { a: 1 } });
  });

  it.each([
    ['not json', { code: 'bad_json' }],
    ['[]', { code: 'bad_request' }],
    ['{"op":"say","text":"hi"}', { code: 'bad_request' }],
    ['{"id":"r1"}', { id: 'r1', code: 'bad_request' }],
    ['{"op":"fly","id":"r1"}', { id: 'r1', code: 'unknown_op' }],
    ['{"op":"say","id":"r1","text":"  "}', { id: 'r1', code: 'bad_request' }],
    ['{"op":"answer","id":"r1"}', { id: 'r1', code: 'bad_request' }],
    ['{"op":"refreshTurnCredentials","id":"r1"}', { id: 'r1', code: 'bad_request' }],
    ['{"op":"open","id":"r1","conversationId":"c"}', { id: 'r1', code: 'bad_request' }],
  ])('%s is refused', (line, expected) => {
    const r = parseRequest(line);
    expect(isBad(r)).toBe(true);
    expect(r).toMatchObject(expected);
  });
});
