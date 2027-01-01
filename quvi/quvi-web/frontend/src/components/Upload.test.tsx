import { cleanup, fireEvent, render } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { Upload } from './Upload';

afterEach(cleanup);

// Locks: a drop skips the picker's type filter, so `accept` is checked again — a wrong file is turned away, not taken.
test('a dropped file of a type accept does not list is rejected, and an accepted one is taken and named', () => {
  const onFile = vi.fn();
  const onReject = vi.fn();
  const { container } = render(<Upload accept=".csv,.xlsx" onFile={onFile} onReject={onReject} />);
  const area = container.querySelector('.upload')!;
  const drop = (name: string) => fireEvent.drop(area, { dataTransfer: { files: [new File(['x'], name)] } });

  drop('notes.pdf');
  expect(onFile).not.toHaveBeenCalled();
  expect(onReject).toHaveBeenCalledTimes(1);

  drop('Sales.XLSX');
  expect(onFile).toHaveBeenCalledTimes(1);
  expect(container.textContent).toContain('Sales.XLSX');
});
