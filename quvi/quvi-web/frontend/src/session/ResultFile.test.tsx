import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ResultFile } from './ResultFile';

afterEach(cleanup);

describe('ResultFile', () => {
  it('clicking the download button downloads without opening the canvas; clicking the rest opens the canvas', () => {
    const onOpen = vi.fn();
    const onDownload = vi.fn();

    render(
      <ResultFile
        name="outputs/신입사원 온보딩 안내서 (예시).hwpx"
        size={48_200}
        onOpen={onOpen}
        onDownload={onDownload}
        testId="file-f1"
      />,
    );

    const card = screen.getByTestId('file-f1');
    const downloadBtn = screen.getByTestId('file-f1-download');
    expect(downloadBtn.getAttribute('aria-label')).toContain('신입사원 온보딩 안내서 (예시).hwpx');

    fireEvent.click(downloadBtn);
    expect(onDownload).toHaveBeenCalledTimes(1);
    expect(onOpen).not.toHaveBeenCalled();

    fireEvent.click(card);
    expect(onOpen).toHaveBeenCalledTimes(1);
    expect(onDownload).toHaveBeenCalledTimes(1);

    const mainBtn = card.querySelector('.result-box__main')!;
    fireEvent.click(mainBtn);
    expect(onOpen).toHaveBeenCalledTimes(2);
    expect(onDownload).toHaveBeenCalledTimes(1);
  });

  it('omits the download button when onDownload is not provided', () => {
    const onOpen = vi.fn();

    render(<ResultFile name="report.pdf" onOpen={onOpen} testId="file-f2" />);

    expect(screen.queryByTestId('file-f2-download')).toBeNull();
    fireEvent.click(screen.getByTestId('file-f2'));
    expect(onOpen).toHaveBeenCalledTimes(1);
  });
});
