// 부품 견본 — 개발 서버에서만 연다(`npm run dev` → /parts.html). 빌드에 들지 않는다.
// ?theme=dark 로 어두운 테마(solarized-light·solarized-dark·dracula·nord 도), ?part=<부품> 으로 그 부품만, ?lang=en 으로 영어.
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { setTheme, THEMES } from '../../theme';
import '../../styles/tokens.css';
import '../index.css';
import './gallery.css';
import { BrowseParts } from './browse';
import { DataParts } from './data';
import { EditorParts } from './editor';
import { FormParts } from './form';
import { GuideParts } from './guide';
import { LayerParts } from './layer';
import { ListParts } from './list';
import { SharedParts } from './shared';

const params = new URLSearchParams(window.location.search);
setTheme(THEMES.find((t) => t.id === params.get('theme'))?.id ?? 'light');
if (params.get('lang') === 'en') document.documentElement.lang = 'en';

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <main className="gallery">
      <ListParts />
      <FormParts />
      <LayerParts />
      <SharedParts />
      <EditorParts />
      <DataParts />
      <GuideParts />
      <BrowseParts />
    </main>
  </StrictMode>,
);
