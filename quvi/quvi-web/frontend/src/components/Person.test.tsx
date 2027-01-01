import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { Person } from './Person';

afterEach(cleanup);

// Locks: a person shows by name with the account id on hover; an account with no name shows the id bare, with nothing to hover.
test('a named person carries the id as its tooltip, a nameless one is the bare id', () => {
  const named = render(<Person userId="user1" name="User One" />);
  const span = named.container.querySelector('.person');
  expect(span?.textContent).toBe('User One');
  expect(span?.getAttribute('data-tooltip')).toBe('user1');
  cleanup();

  const bare = render(<Person userId="user1" />);
  expect(bare.container.innerHTML).toBe('user1');
});
