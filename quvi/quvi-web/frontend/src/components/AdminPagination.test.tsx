import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { AdminPagination } from './AdminPagination';

afterEach(cleanup);

// Locks: a long run of pages shows the first, the last and two either side of the current one, the rest folded into a gap.
test('a long run of pages keeps the ends and the neighbours of the current page and folds the rest', () => {
  render(<AdminPagination page={8} pageCount={20} onPage={() => {}} />);
  const numbers = screen.getAllByRole('button').map((b) => b.textContent).filter((s) => /^\d+$/.test(s ?? ''));
  expect(numbers).toEqual(['1', '6', '7', '8', '9', '10', '20']);
  expect(screen.getByRole('button', { name: '8' }).getAttribute('aria-current')).toBe('page');
});

test('the edge arrows cannot leave the range, and a single page draws no bar', () => {
  const onPage = vi.fn();
  const { container, rerender } = render(<AdminPagination page={1} pageCount={3} onPage={onPage} />);
  expect((screen.getByRole('button', { name: 'Previous page' }) as HTMLButtonElement).disabled).toBe(true);
  fireEvent.click(screen.getByRole('button', { name: 'Next page' }));
  expect(onPage).toHaveBeenLastCalledWith(2);

  rerender(<AdminPagination page={1} pageCount={1} onPage={onPage} />);
  expect(container.innerHTML).toBe('');

  // a note stands even then, with no button to a page that is not there
  rerender(<AdminPagination steps page={1} pageCount={1} onPage={onPage} note="4 found" />);
  expect(container.textContent).toBe('4 found');
  expect(screen.queryAllByRole('button')).toHaveLength(0);
});
