import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
// 토큰 시트와 부품이 화면 CSS 보다 먼저 실린다 — 같은 무게의 규칙에서 화면의 배치가 이긴다.
import './styles/tokens.css';
import './components/index.css';
import { App } from './App';
import './screen/size';
import { answerInstalledApp, askBeforeUnload, watchTyping } from './desktop/unsent';
import { watchPointer } from './screen/hands';
import { watchKeys } from './screen/ready';
import { keepWindowUnderDialog } from './session/workspace/closeTabKey';
import { refuseStrayFiles } from './shell/strayFiles';

watchTyping();
askBeforeUnload();
watchPointer();
watchKeys();
answerInstalledApp();
refuseStrayFiles();
keepWindowUnderDialog();

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
