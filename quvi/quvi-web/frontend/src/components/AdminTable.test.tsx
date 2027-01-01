import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, expect, test } from 'vitest';
import { SortHeader, type Sort } from './AdminTable';

afterEach(cleanup);

function Head() {
  const [sort, setSort] = useState<Sort>({ col: 'name', dir: 'asc' });
  return (
    <table><thead><tr>
      <SortHeader column="name" sort={sort} onSort={setSort}>Name</SortHeader>
      <SortHeader column="tokens" sort={sort} onSort={setSort} firstDir="desc">Tokens</SortHeader>
    </tr></thead></table>
  );
}

// Locks: a press on another column starts at its first direction, a press on the sorted one flips it, and only the sorted
// head says how it is sorted.
test('pressing a sort head sorts by it, pressing again flips, and only the sorted head carries aria-sort', () => {
  render(<Head />);
  const head = (name: string) => screen.getByRole('button', { name }).closest('th')!;
  expect(head('Name').getAttribute('aria-sort')).toBe('ascending');
  expect(head('Tokens').hasAttribute('aria-sort')).toBe(false);

  fireEvent.click(screen.getByRole('button', { name: 'Tokens' }));
  expect(head('Tokens').getAttribute('aria-sort')).toBe('descending');
  expect(head('Name').hasAttribute('aria-sort')).toBe(false);

  fireEvent.click(screen.getByRole('button', { name: 'Tokens' }));
  expect(head('Tokens').getAttribute('aria-sort')).toBe('ascending');
});
