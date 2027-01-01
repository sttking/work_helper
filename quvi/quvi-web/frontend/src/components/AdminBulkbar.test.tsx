import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { AdminBulkbar } from './AdminBulkbar';

afterEach(cleanup);

// Locks: with nothing picked there is no bar at all — never a bar of disabled buttons that cannot say why.
test('the bar exists only while something is picked', () => {
  const { container, rerender } = render(<AdminBulkbar count={0} actions={<button type="button">Delete</button>} />);
  expect(container.innerHTML).toBe('');
  rerender(<AdminBulkbar count={2} actions={<button type="button">Delete</button>} />);
  expect(container.querySelector('.admin-bulkbar__count')?.textContent).toBe('2 selected');
});
