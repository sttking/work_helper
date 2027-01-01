import { saveByHand, useDownload } from '../screen/downloads';
import { downloadFile, fileAddress, readFile } from './api';
import { PictureFile } from './PictureFile';
import { ResultFile } from './ResultFile';

/** 대화의 작업 공간에 있는 파일 하나 — 그림이면 썸네일, 아니면 결과 파일의 상자. 카드를 누르면 오른쪽 판에서 열리고, 내려받기 단추로 바로 내려받는다. */
export function SessionFile({ sessionId, name, size, open, onOpen, testId }: {
  sessionId: string; name: string; size?: number; open?: boolean; onOpen: () => void; testId?: string;
}) {
  const save = () => downloadFile(sessionId, name);
  const at = useDownload({ what: 'file', name, open, save });
  return (
    <PictureFile name={name} size={size} source={fileAddress(sessionId, name)} read={() => readFile(sessionId, name)} onOpen={onOpen} testId={testId} at={at}>
      <ResultFile name={name} size={size} open={open} onOpen={onOpen} onDownload={() => saveByHand(save)} testId={testId} at={at} />
    </PictureFile>
  );
}
