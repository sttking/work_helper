// 보고서에서 옮긴 앱의 동작 줄 — 보고서 화면이 문서 둘레에 두던 [최신 데이터로 갱신] 과 ⋯ 「공유하기」의 PPT·HTML 이다.
// web_quvi 의 dashboard.js(갱신)·dashboard/download-menu.js·pptx-export.js·html-export.js 를 옮긴 것이고, 말과 숫자는 그대로다.
// 다른 것은 길뿐이다: 화면은 제 서버 길을 불렀고 앱은 호스트를 거쳐 데이터 표면의 일반 도구를 부른다 — 갱신은
// ReadDataEndpoint(snapshot:"refresh")(내 행을 읽는 일이라 읽기 도구), 파일은 PlanReportPptx·ExportReportPptx·ExportReportHtml, 저장은 호스트의 ui/download-file.
// 부르는 손은 report-compat.js 가 한 번 건네준다(window.__qvReportActions) — 그 밖의 도구도, 앱이 읽지 않는 Data Endpoint 도
// 이 손으로는 부를 수 없다.
//
// 줄은 <body> 밖(<html> 의 마지막 자식)의 shadow root 에 선다 — 보고서의 CSS 가 줄을 덮지 않고, 화면 읽기(report-layout.js,
// <body> 만 읽는다)와 HTML 파일(보고서 문서의 원본을 보낸다)에 줄이 실리지 않는다. 줄은 문서 위에 비워 둔 제 띠(BAND_PX)에 서고
// 문서와 함께 스크롤된다 — 보고서 위에 떠 있으면 보고서 오른쪽 위의 탭·단추를 가린다.
//
// 콘솔이 페이지 앞에 얹은 것(page-files.js)으로 돌면 두 가지가 다르다: 파일은 앱이 아니라 콘솔이 부른 도구로 만들어 받을 수 있는 형식을 콘솔이
// 말하고(PDF 는 이 길에만 있고 브라우저가 그린다 — page-pdf.js), 보고서가 아닌 페이지에도 서되 그때는 줄 없이 담기 줄과 미리보기 창만 쓴다.
//
// ⛔ 모듈이 아니다 — 앱의 index.html 머리에서 report-compat.js·report-layout.js 바로 뒤, 보고서의 어떤 script 보다 앞에 선다. 그
// 자리여야 손을 보고서보다 먼저 받는다.
(function () {
    'use strict';

    var shell = typeof quviPageFiles === 'undefined' ? null : quviPageFiles;
    var desk = (shell && shell.desk) || null;
    var take = window.__qvReportActions;
    if (shell ? !desk : typeof take !== 'function') return;
    var host = null;
    // 화면 읽기와 장의 줄 셈(report-layout.js) — 이 파일 바로 앞에 실려 있다.
    var layoutKit = window.__qvReportLayout || null;

    // 문서 위의 띠 높이 — 줄(높이 36px)의 위아래 6px 여백까지. report-actions.css 의 .report-actions 위치와 같이 고친다.
    var BAND_PX = 48;
    // 띠의 높이를 화면 읽기(report-layout.js)에 알리는 <html> 속성 — 띠는 보고서의 것이 아니라 장의 좌표에서 뺀다.
    var BAND_ATTR = 'data-qv-actions-band';
    var PPTX_MIME = 'application/vnd.openxmlformats-officedocument.presentationml.presentation';
    // 보고서 문서의 원본(VFS 를 보고서 화면처럼 한 문서로 합친 것) — HTML 을 고를 때만 싣는다.
    var DOCUMENT_FILE = 'report-document.js';
    var DOCUMENT_GLOBAL = '__quviReportDocument';
    // 이미지로 굽는 그림(SVG 등)이 많아도 이 안에는 끝난다. 넘기면 화면 읽기가 멈춘 것으로 본다.
    var COLLECT_TIMEOUT_MS = 15000;
    // PDF 로 담을 때는 긴 페이지를 끝까지 내려 보고 글꼴과 그림까지 싣는다.
    var TAKE_TIMEOUT_MS = 60000;
    // report-layout.js 가 내는 그림의 모양 — 그 밖은 미리보기에 싣지 않는다.
    var REPORT_IMAGE_DATA_URL = /^data:image\/(png|jpe?g);base64,/i;
    // 고르는 손이 멈춘 뒤에 묻는다 — 체크 한 번에 한 번씩 물으면 앞선 답이 늦게 도착해 화면이 되돌아간다.
    var PREVIEW_DELAY_MS = 200;
    // 배포가 그 형식을 닫았다는 답 — 앱의 manifest 가 그 도구를 적지 않았을 때(호스트)와, 이 사람에게 열리지 않은 도구일 때(데이터 표면).
    var CLOSED = [/not declared in this app's manifest/i, /is not available/i];
    // 사람이 저장을 물리쳤거나 다른 파일을 묻는 중이다 — 콘솔이 이미 사람에게 말했다.
    var NOT_SAVED = [/denied by user/i, /waiting for the person/i];

    var WORDS = {
        ko: {
            'report.defaultTitle': '보고서',
            'refresh': '최신 데이터로 갱신',
            'refresh.refused': '{0} 은(는) 갱신하지 못해 전의 숫자를 그대로 둡니다 — {1}',
            'refresh.failed': '갱신에 실패했습니다.',
            'refresh.reopen': '나머지는 갱신했습니다. 앱을 다시 열면 새 숫자가 보입니다.',
            'refresh.capturing': '화면을 담는 동안에는 갱신하지 않습니다. 담기를 마치거나 취소한 뒤 갱신하세요.',
            'more': '다른 작업',
            'share': '공유하기',
            'download.pptHint': '고른 화면마다 한 장 · 차트 편집 가능',
            'download.pdfHint': '보이는 모습 그대로 · 긴 화면은 여러 쪽',
            'download.htmlHint': '파일 하나 · 브라우저에서 바로 열림 · 숫자 고정',
            'download.stillLoading': '보고서를 불러오는 중입니다. 화면이 다 그려진 뒤 다시 시도하세요.',
            'download.closed': '이 배포에서는 {0} 로 내려받지 않습니다.',
            'htmlExport.failed': 'HTML 파일을 만들지 못했습니다.',
            'capture.hint': '담을 화면을 띄운 뒤 <b>[이 화면 담기]</b> 를 누르세요 — 상세 화면·팝업·다른 페이지도 같은 방법입니다.',
            'capture.add': '이 화면 담기',
            'capture.working': '화면을 담는 중…',
            'capture.preview': '미리보기',
            'cancel': '취소',
            'close': '닫기',
            'download': '내려받기',
            'pptx.title': '{0} 로 내려받기',
            'pptx.hint': '왼쪽에서 담을 구역을 고르고, <b>미리보기에서 직접 끌어</b> 자리를 정합니다. 다른 구역 <b>옆에</b> 놓으면 한 줄로 나란히, <b>위아래</b>에 놓으면 그 구역 앞뒤로 새 줄이 됩니다. 어떻게 놓든 화면 하나는 슬라이드 한 장에 담깁니다.',
            'pdf.added': '{0} — {1}번째 화면으로 담았습니다.',
            'pdf.count': '화면 {0}개 담김',
            'pdf.preview': 'PDF 미리보기',
            'pdf.pages': '{0}쪽',
            'pdf.page': '{0} / {1}쪽',
            'pdf.drawing': '쪽을 그리는 중입니다 — {0} / {1}',
            'pdf.tooLong': '화면을 읽는 데 너무 오래 걸려 담지 못했습니다. 다시 시도하세요.',
            'capture.other': '{0} 로 화면을 담는 중입니다. 마치거나 취소한 뒤 다시 시도하세요.',
            'pptx.slides': '담은 화면',
            'pptx.selectAll': '전체 선택',
            'pptx.clearAll': '전체 해제',
            'pptx.screenOrder': '화면 순서로',
            'pptx.slidePreview': '슬라이드 미리보기',
            'pptx.edit': '구역·배치 수정',
            'pptx.previewOnly': '미리보기만 보기',
            'pptx.kind.chart': '차트',
            'pptx.kind.table': '표',
            'pptx.kind.image': '그림',
            'pptx.kind.modal': '팝업',
            'pptx.stillLoading': '보고서를 불러오는 중입니다. 화면이 다 그려진 뒤 담으세요.',
            'pptx.readFailed': '보고서 화면을 읽지 못했습니다.',
            'pptx.readRetry': '보고서 화면을 읽지 못했습니다. 다시 시도하세요.',
            'pptx.nothingToAdd': '이 화면에는 담을 것이 없습니다.',
            'pptx.alreadyAdded': '이미 담긴 화면입니다.',
            'pptx.viewName': '화면 {0}',
            'pptx.added': '{0} — {1}장째로 담았습니다.',
            'pptx.slideCount': '{0}장 담김',
            'pptx.buildFailed': '{0} 파일을 만들지 못했습니다.',
            'pptx.block.include': '이 구역 담기',
            'pptx.block.line': '{0}번째 줄',
            'pptx.block.unnamed': '이름 없는 구역',
            'pptx.block.count': '{0} / {1} 구역',
            'pptx.slide.remove': '이 장 빼기',
            'pptx.noSlides': '담은 장이 없습니다. 담을 화면을 띄운 뒤 [이 화면 담기] 를 누르세요.',
            'pptx.drop.bottom': '맨 아래에 새 줄로 놓기',
            'pptx.drop.thisBlock': '이 구역',
            'pptx.drop.left': '{0} 왼쪽에 나란히 (한 줄)',
            'pptx.drop.right': '{0} 오른쪽에 나란히 (한 줄)',
            'pptx.drop.above': '{0} 위에 새 줄',
            'pptx.drop.below': '{0} 아래에 새 줄',
            'pptx.pickBlock': '담을 구역을 하나 이상 고르세요.',
            'pptx.previewFailed': '미리보기를 만들지 못했습니다.',
            'pptx.plan.columns': '한 장 · {0} 칸으로 나눠 담깁니다.',
            'pptx.plan.single': '한 장에 담깁니다.',
            'pptx.drag.title': '끌어서 옮기기 — 옆에 놓으면 한 줄, 위아래에 놓으면 새 줄'
        },
        en: {
            'report.defaultTitle': 'Report',
            'refresh': 'Refresh with the latest data',
            'refresh.refused': '{0} could not be refreshed, so it keeps the earlier numbers — {1}',
            'refresh.failed': 'Could not refresh.',
            'refresh.reopen': 'The rest was refreshed. Open the app again to see the new numbers.',
            'refresh.capturing': 'Refreshing waits while you capture screens. Finish or cancel the capture, then refresh.',
            'more': 'More actions',
            'share': 'Share',
            'download.pptHint': 'One slide per chosen screen · editable charts',
            'download.pdfHint': 'Just as it looks · a long screen takes several pages',
            'download.htmlHint': 'A single file · opens in any browser · fixed numbers',
            'download.stillLoading': 'The report is loading. Try again once the view has finished drawing.',
            'download.closed': 'This deployment does not download reports as {0}.',
            'htmlExport.failed': 'Could not create the HTML file.',
            'capture.hint': 'Bring up the screen to capture, then press <b>[Capture this screen]</b> — the same works for detail screens, pop-ups and other pages.',
            'capture.add': 'Capture this screen',
            'capture.working': 'Capturing the screen…',
            'capture.preview': 'Preview',
            'cancel': 'Cancel',
            'close': 'Close',
            'download': 'Download',
            'pptx.title': 'Download as {0}',
            'pptx.hint': 'Pick the sections to include on the left, then <b>drag them in the preview</b> to place them. Drop one <b>next to</b> another section to line them up in a row; drop it <b>above or below</b> to start a new row before or after that section. However you place them, one screen fits on one slide.',
            'pdf.added': '{0} — added as screen {1}.',
            'pdf.count': '{0} screen(s) added',
            'pdf.preview': 'PDF preview',
            'pdf.pages': '{0} page(s)',
            'pdf.page': 'Page {0} of {1}',
            'pdf.drawing': 'Drawing the pages — {0} of {1}',
            'pdf.tooLong': 'Reading the view took too long, so it was not added. Try again.',
            'capture.other': 'Screens are being captured for {0}. Finish or cancel that, then try again.',
            'pptx.slides': 'Captured screens',
            'pptx.selectAll': 'Select all',
            'pptx.clearAll': 'Clear all',
            'pptx.screenOrder': 'Screen order',
            'pptx.slidePreview': 'Slide preview',
            'pptx.edit': 'Edit sections · layout',
            'pptx.previewOnly': 'Preview only',
            'pptx.kind.chart': 'Chart',
            'pptx.kind.table': 'Table',
            'pptx.kind.image': 'Image',
            'pptx.kind.modal': 'Pop-up',
            'pptx.stillLoading': 'The report is loading. Add it once the view has finished drawing.',
            'pptx.readFailed': 'Could not read the report view.',
            'pptx.readRetry': 'Could not read the report view. Try again.',
            'pptx.nothingToAdd': 'There is nothing to add from this view.',
            'pptx.alreadyAdded': 'This view is already added.',
            'pptx.viewName': 'View {0}',
            'pptx.added': '{0} — added as slide {1}.',
            'pptx.slideCount': '{0} slide(s) added',
            'pptx.buildFailed': 'Could not create the {0} file.',
            'pptx.block.include': 'Include this block',
            'pptx.block.line': 'Row {0}',
            'pptx.block.unnamed': 'Unnamed block',
            'pptx.block.count': '{0} / {1} blocks',
            'pptx.slide.remove': 'Remove this slide',
            'pptx.noSlides': 'No slides added. Open the view you want and press [Capture this screen].',
            'pptx.drop.bottom': 'Place as a new row at the bottom',
            'pptx.drop.thisBlock': 'this block',
            'pptx.drop.left': 'Side by side, left of {0} (same row)',
            'pptx.drop.right': 'Side by side, right of {0} (same row)',
            'pptx.drop.above': 'New row above {0}',
            'pptx.drop.below': 'New row below {0}',
            'pptx.pickBlock': 'Pick at least one block to include.',
            'pptx.previewFailed': 'Could not create the preview.',
            'pptx.plan.columns': 'One slide · split into {0} columns.',
            'pptx.plan.single': 'Fits on one slide.',
            'pptx.drag.title': 'Drag to move — drop beside to share a row, above or below for a new row'
        }
    };
    var words = WORDS.en;
    var language = 'en';

    function t(key) {
        var text = words[key] || WORDS.en[key] || key;
        var args = Array.prototype.slice.call(arguments, 1);
        return text.replace(/\{(\d+)\}/g, function (m, i) { return args[i] == null ? m : String(args[i]); });
    }

    function escapeHtml(value) {
        return String(value == null ? '' : value).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    // ── 자리 ────────────────────────────────────────────────────────────────

    var shadowHost = null;
    var root = null;
    // PDF 는 콘솔만 만든다 — 콘솔이 그 형식을 말하기 전에는 없다.
    var closed = { pptx: false, pdf: true, html: false };
    var NAMES = { pptx: 'PPT', pdf: 'PDF', html: 'HTML' };
    var MIMES = { pptx: PPTX_MIME, pdf: 'application/pdf' };
    // 보고서에서 옮긴 앱의 줄인가 — 그 밖의 페이지에는 줄도 띠도 세우지 않는다.
    var withBar = false;
    var lastSaid = '';
    var refreshing = false;
    var running = false;

    function $(id) {
        return root ? root.querySelector('#' + id) : null;
    }

    function mount() {
        var context = host.context();
        language = String(context.lang || (navigator && navigator.language) || '').toLowerCase().indexOf('ko') === 0 ? 'ko' : 'en';
        words = WORDS[language];
        shadowHost = document.createElement('div');
        shadowHost.setAttribute('data-qv-report-actions', '');
        // 보고서의 CSS 가 이 자리를 문서 흐름에 넣지 못하게 — 문서 맨 위에 높이 없이 가로로 걸쳐, 줄이 띠 안의 오른쪽에 선다.
        if (shadowHost.style && shadowHost.style.setProperty) {
            shadowHost.style.setProperty('all', 'initial', 'important');
            shadowHost.style.setProperty('position', 'absolute', 'important');
            shadowHost.style.setProperty('inset', '0 0 auto 0', 'important');
            shadowHost.style.setProperty('height', '0', 'important');
            shadowHost.style.setProperty('z-index', '2147483000', 'important');
        }
        applyTheme(context.theme);
        root = shadowHost.attachShadow ? shadowHost.attachShadow({ mode: 'closed' }) : shadowHost;
        root.innerHTML = markup();
        if (withBar) reserveBand();
        document.documentElement.appendChild(shadowHost);
        wire();
        syncBar();
        host.onContext(function (next) { applyTheme(next.theme); });
    }

    // 보고서가 <html> 에 둔 위 여백은 남기고 그 위에 띠를 더한다. 띠의 바탕은 보고서의 바탕이 그대로 비친다.
    function reserveBand() {
        var html = document.documentElement;
        if (!html.style || !html.style.setProperty) return;
        var own = typeof getComputedStyle === 'function' ? parseFloat(getComputedStyle(html).paddingTop) || 0 : 0;
        html.style.setProperty('padding-top', (own + BAND_PX) + 'px', 'important');
        html.setAttribute(BAND_ATTR, String(BAND_PX));
    }

    function applyTheme(theme) {
        if (shadowHost) shadowHost.setAttribute('data-theme', theme === 'dark' ? 'dark' : 'light');
    }

    var ICON_REFRESH = '<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true" fill="none" stroke="currentColor" '
        + 'stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 12a9 9 0 1 1-2.64-6.36"/>'
        + '<path d="M21 3v6h-6"/></svg>';
    var ICON_MORE = '<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true" fill="currentColor">'
        + '<circle cx="5" cy="12" r="1.8"/><circle cx="12" cy="12" r="1.8"/><circle cx="19" cy="12" r="1.8"/></svg>';

    function markup() {
        // 얹은 것은 번들의 파일을 부를 수 없는 페이지에도 서므로 스타일을 제 안에 든다.
        var styles = shell ? '<style>' + shell.css + '</style>'
            : '<link rel="stylesheet" href="_kit/tokens.css"><link rel="stylesheet" href="_kit/report-actions.css">';
        return styles + (withBar ? barMarkup() : '') + '<div class="report-actions__sight" id="qvSight">'
            // 담기 줄. PPT·PDF 를 고르면 파일도 창도 아니고 이것이 먼저 선다 — 담을 화면은 사용자가 페이지를 직접 눌러 띄운다.
            + '<div class="pptx-capture-bar" id="pptxCaptureBar" hidden>'
            + '<span class="pptx-capture-bar__text">' + t('capture.hint') + '</span>'
            + '<span class="pptx-capture-bar__count" id="pptxCaptureCount" role="status"></span>'
            + '<button type="button" class="pptx-capture-bar__btn pptx-capture-bar__btn--add" id="pptxCaptureAdd">'
            + escapeHtml(t('capture.add')) + '</button>'
            + '<button type="button" class="pptx-capture-bar__btn" id="pptxCapturePreview">' + escapeHtml(t('capture.preview'))
            + '</button>'
            + '<button type="button" class="pptx-capture-bar__btn" id="pptxCaptureCancel">' + escapeHtml(t('cancel'))
            + '</button></div>'
            + modalMarkup()
            + '<div class="report-actions__toasts" id="qvToasts" role="status" aria-live="polite"></div></div>';
    }

    function barMarkup() {
        return '<div class="report-actions" role="toolbar" aria-label="' + escapeHtml(t('more')) + '">'
            + '<button type="button" class="report-actions__btn" id="qvRefresh" title="' + escapeHtml(t('refresh'))
            + '" aria-label="' + escapeHtml(t('refresh')) + '">' + ICON_REFRESH + '</button>'
            + '<div class="report-actions__more" id="qvMoreGroup">'
            + '<button type="button" class="report-actions__btn" id="qvMore" aria-haspopup="menu" aria-expanded="false" title="'
            + escapeHtml(t('more')) + '" aria-label="' + escapeHtml(t('more')) + '">' + ICON_MORE + '</button>'
            + '<div class="report-actions__menu" id="qvMoreMenu" role="menu" hidden>'
            + '<div class="report-actions__group" role="presentation">' + escapeHtml(t('share')) + '</div>'
            + menuItem('pptx', 'qvPptxItem', 'PPT', t('download.pptHint'))
            + menuItem('pdf', 'qvPdfItem', 'PDF', t('download.pdfHint'))
            + menuItem('html', 'qvHtmlItem', 'HTML', t('download.htmlHint'))
            + '</div></div></div>';
    }

    function menuItem(format, id, name, hint) {
        return '<button type="button" class="report-actions__item" role="menuitem" data-format="' + format + '" id="' + id + '">'
            + '<span class="report-actions__item-name">' + name + '</span>'
            + '<span class="report-actions__item-hint">' + escapeHtml(hint) + '</span></button>';
    }

    // web_quvi 의 pptx-export-modal.html — 담아 둔 장들을 보고 무엇을 어떤 순서로 실을지 고르는 창. 처음에는 미리보기만 보이고,
    // 고르고 옮기는 손잡이는 [구역·배치 수정] 을 눌러야 드러난다(`is-editing`).
    function modalMarkup() {
        return '<div class="pptx-export-overlay" id="pptxExportModal" hidden>'
            + '<div class="pptx-export-modal" role="dialog" aria-modal="true" aria-labelledby="pptxExportTitle">'
            + '<div class="pptx-export__header"><div class="pptx-export__head">'
            + '<h2 class="pptx-export__title" id="pptxExportTitle"></h2>'
            + '<span class="info-tip" tabindex="0" aria-label="' + escapeHtml(t('pptx.hint').replace(/<[^>]+>/g, ''))
            + '"><span aria-hidden="true">i</span><span class="info-tip__body" role="tooltip">' + t('pptx.hint')
            + '</span></span></div>'
            + '<button type="button" class="pptx-export__close" id="pptxExportClose" aria-label="' + escapeHtml(t('close'))
            + '">&times;</button></div>'
            + '<div class="pptx-export__tabs" id="pptxExportSlides" role="tablist" aria-label="'
            + escapeHtml(t('pptx.slides')) + '"></div>'
            + '<div class="pptx-export__body"><div class="pptx-export__picker"><div class="pptx-export__toolbar">'
            + '<button type="button" class="pptx-export__bulk" id="pptxExportAll">' + escapeHtml(t('pptx.selectAll')) + '</button>'
            + '<button type="button" class="pptx-export__bulk" id="pptxExportNone">' + escapeHtml(t('pptx.clearAll')) + '</button>'
            + '<button type="button" class="pptx-export__bulk" id="pptxExportReset">' + escapeHtml(t('pptx.screenOrder'))
            + '</button><span class="pptx-export__count" id="pptxExportCount"></span></div>'
            + '<div class="pptx-export__list" id="pptxExportList"></div></div>'
            + '<div class="pptx-export__preview"><div class="pptx-export__slide" aria-label="'
            + escapeHtml(t('pptx.slidePreview')) + '"><div class="pptx-export__canvas" id="pptxExportSlide"></div></div>'
            + '<div class="page-preview" id="pdfPages" tabindex="0" role="group" aria-label="' + escapeHtml(t('pdf.preview')) + '"></div>'
            + '<p class="pptx-export__note" id="pptxExportNote" role="status"></p></div></div>'
            + '<div class="pptx-export__footer">'
            + '<button type="button" class="pptx-export__bulk pptx-export__edit" id="pptxExportEdit">' + escapeHtml(t('pptx.edit'))
            + '</button>'
            + '<button type="button" class="pptx-export__bulk pptx-export__edit pptx-export__edit--done" id="pptxExportPreviewOnly" '
            + 'hidden>' + escapeHtml(t('pptx.previewOnly')) + '</button>'
            + '<button type="button" class="report-actions__button" id="pptxExportCancel">' + escapeHtml(t('cancel')) + '</button>'
            + '<button type="button" class="report-actions__button report-actions__button--primary" id="pptxExportConfirm">'
            + escapeHtml(t('download')) + '</button></div></div></div>';
    }

    function on(id, type, fn) {
        var el = $(id);
        if (el) el.addEventListener(type, fn);
    }

    function wire() {
        on('qvRefresh', 'click', function () { refresh(); });
        on('qvMore', 'click', function () { toggleMenu(); });
        on('qvPptxItem', 'click', function () { closeMenu(); run('pptx'); });
        on('qvPdfItem', 'click', function () { closeMenu(); run('pdf'); });
        on('qvHtmlItem', 'click', function () { closeMenu(); run('html'); });
        // 메뉴는 바깥을 누르면 닫힌다 — 보고서 위를 누른 것은 이 자리(shadow host) 밖의 사건이다.
        document.addEventListener('click', function (e) {
            if (!shadowHost.contains(e.target)) closeMenu();
        });
        root.addEventListener('click', function (e) {
            if (!(e.target.closest && e.target.closest('#qvMoreGroup'))) closeMenu();
        });
        document.addEventListener('keydown', function (e) {
            if (e.key !== 'Escape') return;
            closeMenu();
            if (isOpen($('pptxExportModal'))) closePreview();
        });

        // 담기 줄. [취소] 만이 전부를 버린다 — 창의 닫기는 담기 줄로 되돌아갈 뿐이다.
        on('pptxCaptureAdd', 'click', function () { capture(); });
        on('pptxCapturePreview', 'click', function () { openPreview(); });
        on('pptxCaptureCancel', 'click', function () { exitCapture(); });

        var overlay = $('pptxExportModal');
        if (overlay) {
            overlay.addEventListener('click', function (e) {
                if (e.target === overlay) closePreview();
            });
        }
        on('pptxExportClose', 'click', function () { closePreview(); });
        on('pptxExportCancel', 'click', function () { closePreview(); });
        on('pptxExportConfirm', 'click', function () { confirm(); });
        on('pptxExportAll', 'click', function () { pickAll(true); });
        on('pptxExportNone', 'click', function () { pickAll(false); });
        on('pptxExportReset', 'click', function () { resetOrder(); });
        on('pptxExportEdit', 'click', function () { switchEditing(true); });
        on('pptxExportPreviewOnly', 'click', function () { switchEditing(false); });

        // 장 목록도 다시 그려진다 — ×는 그 장을 빼고, 나머지 자리를 누르면 그 장을 연다. 체크로 끄지
        // 않는 것은 목록이 곧 사용자가 담은 것이라서다: 끈 채 남은 줄은 담은 적 없는 장으로 읽힌다.
        on('pptxExportSlides', 'click', function (e) {
            var tab = e.target.closest && e.target.closest('[data-slide]');
            if (!tab) return;
            if (e.target.closest('.pptx-export__tab-remove')) removeSlide(Number(tab.dataset.slide));
            else selectSlide(Number(tab.dataset.slide));
        });

        // 줄은 다시 그려지므로 배선은 목록 하나에 건다. 목록이 정하는 것은 담을지 말지뿐이다.
        on('pptxExportList', 'change', function (e) {
            if (e.target.matches && e.target.matches('input[type="checkbox"]')) pick(rowId(e.target), e.target.checked);
        });
        on('pptxExportList', 'mouseover', function (e) { highlight(rowId(e.target)); });
        on('pptxExportList', 'mouseleave', function () { highlight(null); });

        // 자리는 미리보기에서 직접 잡아 옮긴다. 조각도 다시 그려지므로 배선은 슬라이드 칸에 건다.
        on('pptxExportSlide', 'dragstart', onSlideDragStart);
        on('pptxExportSlide', 'dragover', onSlideDragOver);
        on('pptxExportSlide', 'drop', onSlideDrop);
        on('pptxExportSlide', 'dragend', function () { dragId = null; showDropHint(null); renderList(); });
        on('pptxExportSlide', 'mouseover', function (e) {
            var handleNode = e.target.closest && e.target.closest('.pptx-export__handle');
            highlight(handleNode ? handleNode.dataset.blockId : null);
        });
        on('pptxExportSlide', 'mouseleave', function () { highlight(null); });
    }

    function isOpen(el) {
        return !!el && !el.hidden;
    }

    // 무엇을 보일지 — 갱신은 앱이 읽는 Data Endpoint 가 있을 때만, ⋯ 은 남은 형식이 있을 때만(빈 메뉴는 고장으로 읽힌다).
    function syncBar() {
        var refreshBtn = $('qvRefresh');
        if (refreshBtn) refreshBtn.hidden = host.endpoints().length === 0;
        [['pptx', 'qvPptxItem'], ['pdf', 'qvPdfItem']].forEach(function (one) {
            var item = $(one[1]);
            if (!item) return;
            item.hidden = closed[one[0]];
            // 담는 동안 다시 고르는 것은 두 번째 장바구니를 여는 일이 아니다 — 담지 않는 형식(HTML)은 그대로 받는다.
            item.disabled = running || !!picker;
        });
        var html = $('qvHtmlItem');
        if (html) html.hidden = closed.html;
        var group = $('qvMoreGroup');
        if (group) group.hidden = (desk && desk.canvas) || (closed.pptx && closed.pdf && closed.html);
    }

    function toggleMenu() {
        var menu = $('qvMoreMenu');
        if (!menu) return;
        var open = menu.hidden;
        menu.hidden = !open;
        var btn = $('qvMore');
        if (btn) btn.setAttribute('aria-expanded', open ? 'true' : 'false');
    }

    function closeMenu() {
        var menu = $('qvMoreMenu');
        if (menu && !menu.hidden) {
            menu.hidden = true;
            var btn = $('qvMore');
            if (btn) btn.setAttribute('aria-expanded', 'false');
        }
    }

    function toast(message, type, duration) {
        lastSaid = message || lastSaid;
        var box = $('qvToasts');
        if (!box || !message) return;
        var node = document.createElement('div');
        node.className = 'report-actions__toast report-actions__toast--' + (type || 'info');
        node.textContent = message;
        box.appendChild(node);
        setTimeout(function () { node.remove(); }, duration || 3000);
    }

    // ── 도구의 답 ────────────────────────────────────────────────────────────

    // → 도구가 낸 몸 — 데이터 표면의 화면 도구는 {success, data} 로 싸서 낸다.
    function bodyOf(read) {
        var data = read && read.data;
        return data && typeof data === 'object' && data.success === true && 'data' in data ? data.data : data;
    }

    function reasonOf(read) {
        var data = read && read.data;
        if (data && typeof data === 'object') {
            var message = data.message || (data.error && data.error.message) || (typeof data.error === 'string' ? data.error : '');
            if (message) return String(message);
        }
        return (read && read.text) || '';
    }

    function matchesAny(patterns, text) {
        return patterns.some(function (p) { return p.test(text || ''); });
    }

    /** 배포가 그 형식을 닫았으면 그 항목을 거두고 그렇다고 말한다 — 같은 거절을 다시 묻지 않게. */
    function closeIfRefused(format, text) {
        if (!matchesAny(CLOSED, text)) return false;
        closed[format] = true;
        syncBar();
        toast(t('download.closed', NAMES[format]), 'info');
        return true;
    }

    // 콘솔이 형식을 말한 뒤에는 콘솔이 만들고 저장한다. 그 전이거나 콘솔이 얹은 것이 아니면 앱이 제 manifest 의 도구로 한다.
    function callFileTool(name, args) {
        return desk && desk.formats ? desk.call(name, args) : host.callFileTool(name, args);
    }

    function handOver(resource) {
        return desk && desk.formats ? desk.save(resource) : host.download({ contents: [{ type: 'resource', resource: resource }] });
    }

    // → 저장했으면 true. 사람이 물리친 것은 콘솔이 이미 알았으므로 말하지 않는다.
    function save(resource, failed) {
        return handOver(resource).then(function () {
            return true;
        }, function (error) {
            var message = (error && error.message) || '';
            if (!matchesAny(NOT_SAVED, message)) toast(message || failed, 'error');
            return false;
        });
    }

    // ── 갱신 ────────────────────────────────────────────────────────────────
    //
    // 앱이 읽는 Data Endpoint 마다 snapshot:"refresh" — 주인이면 새로 돌려 남기고, 다른 사람이면 제 권한으로 돌 뿐이다(서버가 가른다).
    // 읽기만 부른다: 문서가 품은 쓰기는 이 목록에 없다. 다 되면 호스트에게 문서를 새로 싣게 해 보고서가 처음부터 다시 그린다 —
    // 보고서 화면이 갱신 뒤 문서를 다시 그리던 것과 같고, 다시 실린 문서는 방금 남긴 결과를 읽는다.

    function refresh() {
        if (refreshing) return Promise.resolve();
        // 다시 싣는 동안 담아 둔 장이 사라진다 — 장을 버리는 문은 담기 줄의 [취소] 하나다.
        if (picker) {
            toast(t('refresh.capturing'), 'info');
            return Promise.resolve();
        }
        var endpoints = host.endpoints();
        if (!endpoints.length) return Promise.resolve();
        refreshing = true;
        var btn = $('qvRefresh');
        if (btn) {
            btn.disabled = true;
            btn.classList.add('is-running');
        }
        var refused = [];
        var chain = Promise.resolve();
        // 하나씩 — 보고서 화면의 갱신처럼 DB 에 한꺼번에 몰리지 않게.
        endpoints.forEach(function (endpointId) {
            chain = chain.then(function () {
                return host.refresh(endpointId).then(function (read) {
                    if (read.failed) refused.push([host.labelOf(endpointId), reasonOf(read)]);
                }, function (error) {
                    refused.push([host.labelOf(endpointId), (error && error.message) || String(error)]);
                });
            });
        });
        return chain.then(function () {
            if (!refused.length) {
                return host.reload().then(function () { return true; }, function () {
                    // 다시 싣지 못하는 호스트다 — 새 결과는 남았으니 다시 열면 보인다.
                    toast(t('refresh.reopen'), 'info', 8000);
                    return false;
                });
            }
            refused.forEach(function (r) { toast(t('refresh.refused', r[0], r[1]), 'error', 10000); });
            if (refused.length === endpoints.length) toast(t('refresh.failed'), 'error');
            else toast(t('refresh.reopen'), 'info', 8000);
            return false;
        }).then(function (reloading) {
            // 다시 싣는 중이면 이 문서는 곧 사라진다 — 단추를 풀어 두 번째 갱신을 받지 않는다.
            if (reloading) return;
            refreshing = false;
            if (btn) {
                btn.disabled = false;
                btn.classList.remove('is-running');
            }
        });
    }

    // ── 공유하기 ─────────────────────────────────────────────────────────────

    // 지금 화면을 파일로 옮길 수 없는 까닭 — 데이터를 받는 중이면 덜 찬 화면이 파일이 된다. 알리는 말은 부르는 쪽이 고른다.
    function stillLoading() {
        return refreshing || host.loading();
    }

    function run(format) {
        if (running) return Promise.resolve();
        if (format !== 'html' && picker) return Promise.resolve();
        // 메뉴를 편 뒤에도 화면은 계속 움직인다 — 고른 시점에 다시 본다.
        if (stillLoading()) {
            toast(t('download.stillLoading'), 'info');
            return Promise.resolve();
        }
        return format === 'html' ? exportHtml() : startCapture(format);
    }

    function title() {
        return host.title || t('report.defaultTitle');
    }

    // HTML — 조립은 서버가 한다(보고서 화면의 내려받기와 같은 한 벌). 앱은 보고서 문서의 원본과 이미 받은 dataset 응답을 보낸다:
    // 파일에는 화면이 보던 숫자가 박혀 나가고, 받는 사람은 이 제품도 망도 없이 연다.
    function exportHtml() {
        setRunning(true);
        return loadDocument().then(function (html) {
            return callFileTool('ExportReportHtml', {
                html: html,
                // 화면 위의 고지(Masking·공유·권한)는 앱에 오지 않는다 — Data Endpoint 의 행은 가장 엄한 Masking 으로 나온다.
                notices: [],
                datasets: host.received(),
                title: title(),
                language: language
            });
        }).then(function (read) {
            if (read.failed) {
                if (!closeIfRefused('html', read.text)) toast(reasonOf(read) || t('htmlExport.failed'), 'error');
                return false;
            }
            var file = (bodyOf(read) || {}).file;
            if (!file || typeof file.text !== 'string') {
                toast(t('htmlExport.failed'), 'error');
                return false;
            }
            return save({ uri: file.name || title() + '.html', mimeType: 'text/html', text: file.text }, t('htmlExport.failed'));
        }, function (error) {
            var message = (error && error.message) || '';
            if (!closeIfRefused('html', message)) toast(message || t('htmlExport.failed'), 'error');
            return false;
        }).then(function (saved) {
            setRunning(false);
            return saved;
        });
    }

    var documentText = null;

    function loadDocument() {
        if (typeof documentText === 'string') return Promise.resolve(documentText);
        return new Promise(function (resolve, reject) {
            var script = document.createElement('script');
            script.setAttribute('src', DOCUMENT_FILE);
            script.onload = function () {
                var text = window[DOCUMENT_GLOBAL];
                try {
                    delete window[DOCUMENT_GLOBAL];
                } catch (e) {
                    window[DOCUMENT_GLOBAL] = undefined;
                }
                script.remove();
                if (typeof text !== 'string' || !text) {
                    reject(new Error(t('htmlExport.failed')));
                    return;
                }
                documentText = text;
                resolve(text);
            };
            script.onerror = function () {
                script.remove();
                reject(new Error(t('htmlExport.failed')));
            };
            (document.head || document.documentElement).appendChild(script);
        });
    }

    function setRunning(value) {
        running = value;
        syncBar();
    }

    // ── PPT: 담기 ────────────────────────────────────────────────────────────
    //
    // 한 장의 범위는 화면 읽기(report-layout.js)가 정한다: 떠 있는 층이 있으면 그 층만, 없으면 화면 전체다. 여기서 하는 일은
    // 그때그때 읽어 장바구니에 쌓는 것뿐 — 무엇이 담길 만한지 추정하지 않는다.

    var KIND_PREFIX_KEY = { modal: 'pptx.kind.modal' };
    var KIND_LABEL_KEY = { chart: 'pptx.kind.chart', table: 'pptx.kind.table', image: 'pptx.kind.image' };

    // 담기 모드가 도는 동안의 장바구니. 장(화면)은 담은 <b>그때</b> 읽어 둔 배치를 함께 쥔다 — 내려받을 때 화면을 다시 읽지
    // 않는다(그 사이 사용자가 다른 화면으로 옮겨 갔다). 목록·미리보기는 지금 고른 장 것이다.
    var picker = null;
    var dragId = null;
    var previewTimer = null;
    // 늦게 온 답이 새 선택을 덮지 않게 — 물을 때마다 올리고, 돌아온 표를 그 값과 맞춘다.
    var previewToken = 0;

    /** 담기 모드로 들어간다 — 지금 화면이 첫 장이라, 더 담을 것이 없으면 [미리보기] 로 바로 끝난다. */
    function startCapture(format) {
        if (running || picker) return Promise.resolve();
        picker = { format: format, title: title(), slides: [], current: 0 };
        var bar = $('pptxCaptureBar');
        if (bar) bar.hidden = false;
        syncCaptureBar();
        syncBar();
        return capture().then(function (added) {
            if (!added) exitCapture();
            return added;
        });
    }

    // 긴 화면을 담는 데에는 몇 초가 걸린다 — 그동안 줄이 그렇다고 말한다.
    var capturing = false;

    function captured() {
        capturing = false;
        setRunning(false);
        syncCaptureBar();
    }

    /** 담았으면 true. 읽지 못했거나 이미 담긴 화면이면 false 이고 사유는 토스트가 말한다. */
    function capture() {
        if (!picker || running) return Promise.resolve(false);
        // 담기 줄의 [이 화면 담기] 는 메뉴를 거치지 않으므로 담을 때마다 다시 본다.
        if (stillLoading()) {
            toast(t('pptx.stillLoading'), 'info');
            return Promise.resolve(false);
        }
        setRunning(true);
        capturing = true;
        syncCaptureBar();
        return (picker.format === 'pdf' ? takePages() : collectLayout()).then(function (read) {
            captured();
            return added(read);
        }, function (error) {
            captured();
            toast((error && error.message) || t('pptx.readFailed'), 'error');
            return false;
        });
    }

    function added(read) {
        if (!picker) return false;
        if (!read || !(read.pages ? read.pages.length : read.layout && read.layout.elements && read.layout.elements.length)) {
            toast(t('pptx.nothingToAdd'), 'info');
            return false;
        }
        // 두 번 눌렀거나 같은 자리에서 다시 담은 경우 — 같은 장을 또 만들지 않고 이미 담긴 것을 가리킨다.
        var sig = read.signature || signature(read.layout);
        var already = -1;
        picker.slides.forEach(function (s, i) { if (already < 0 && s.signature === sig) already = i; });
        if (already >= 0) {
            picker.current = already;
            toast(t('pptx.alreadyAdded'), 'info');
            renderSlides();
            return false;
        }
        var label = read.label || t('pptx.viewName', picker.slides.length + 1);
        var slide = read.pages ? { kind: read.kind, label: label, pages: read.pages } : makeSlide(read.kind, label, read.layout);
        slide.signature = sig;
        picker.slides.push(slide);
        picker.current = picker.slides.length - 1;
        syncCaptureBar();
        toast(t(picker.format === 'pdf' ? 'pdf.added' : 'pptx.added', slideName(slide), picker.slides.length), 'success');
        return true;
    }

    function collectLayout() {
        var reader = layoutKit;
        if (!reader || typeof reader.read !== 'function') return Promise.reject(new Error(t('pptx.readFailed')));
        return new Promise(function (resolve, reject) {
            var timer = setTimeout(function () { reject(new Error(t('pptx.readRetry'))); }, COLLECT_TIMEOUT_MS);
            Promise.resolve().then(function () { return reader.read(); }).then(function (read) {
                clearTimeout(timer);
                resolve(read);
            }, function (error) {
                clearTimeout(timer);
                reject(new Error(t('pptx.readFailed') + (error && error.message ? ' ' + error.message : '')));
            });
        });
    }

    // PDF 로 담는 화면 — 배치가 아니라 화면의 사본이다. 쪽은 볼 때나 받을 때 그린다.
    function takePages() {
        var kit = shell && shell.pdf;
        if (!kit || !layoutKit || typeof layoutKit.shownPart !== 'function') return Promise.reject(new Error(t('pptx.readFailed')));
        var part = layoutKit.shownPart();
        return new Promise(function (resolve, reject) {
            var timer = setTimeout(function () { reject(new Error(t('pdf.tooLong'))); }, TAKE_TIMEOUT_MS);
            kit.take(part.root).then(function (took) {
                clearTimeout(timer);
                resolve({ kind: part.kind, label: part.label, signature: took.signature, pages: took.pages });
            }, function (error) {
                clearTimeout(timer);
                reject(new Error(t('pptx.readFailed') + (error && error.message ? ' ' + error.message : '')));
            });
        });
    }

    // 한 번에 한 쪽씩 그린다. 빼거나 취소한 화면의 쪽은 차례가 와도 그리지 않는다.
    var drawing = Promise.resolve();

    function pictureOf(slide, page) {
        if (page.picture) return page.picture;
        var held = picker;
        page.picture = drawing.then(function () {
            if (picker !== held || picker.slides.indexOf(slide) < 0) throw new Error('dropped');
            return shell.pdf.draw(page);
        });
        page.picture.catch(function () { page.picture = null; });
        drawing = page.picture.catch(function () { return null; });
        return page.picture;
    }

    /**
     * 같은 화면인지의 판정 — 요소의 자리와 <b>내용</b>(글·표 칸·차트 값)까지 본다. 크기·요소 수·구역 이름만 보면 표의 다음
     * 페이지나 기간만 바꾼 화면이 모두 "이미 담긴 화면" 으로 거절된다. 그림은 크기만 커서 뺀다.
     */
    function signature(layout) {
        var text = JSON.stringify(layout.elements, function (key, value) { return key === 'image' ? undefined : value; });
        var hash = 5381;
        for (var i = 0; i < text.length; i++) hash = ((hash * 33) ^ text.charCodeAt(i)) >>> 0;
        return Math.round(layout.width) + 'x' + Math.round(layout.height) + ':' + text.length + ':' + hash;
    }

    function syncCaptureBar() {
        if (!picker) return;
        var count = $('pptxCaptureCount');
        if (count) count.textContent = capturing ? t('capture.working') : t(picker.format === 'pdf' ? 'pdf.count' : 'pptx.slideCount', picker.slides.length);
        var add = $('pptxCaptureAdd');
        if (add) add.disabled = capturing;
        var preview = $('pptxCapturePreview');
        if (preview) preview.disabled = capturing || !picker.slides.length;
    }

    function openPreview() {
        if (!picker || !picker.slides.length) return;
        var heading = $('pptxExportTitle');
        if (heading) heading.textContent = t('pptx.title', NAMES[picker.format]);
        var dialog = root.querySelector('.pptx-export-modal');
        if (dialog) dialog.classList.toggle('is-pages', picker.format === 'pdf');
        renderSlides();
        renderList({ preview: false });
        setEditing(false);
        // 미리보기는 창이 뜬 뒤에 그린다 — 감춰진 동안에는 슬라이드 폭이 0 이라 배율을 잴 수 없다.
        var modal = $('pptxExportModal');
        if (modal) modal.hidden = false;
        refreshPreview();
    }

    /** 창만 닫는다 — 담은 장은 그대로고 담기 줄로 돌아간다. */
    function closePreview() {
        setEditing(false);
        highlight(null);
        var modal = $('pptxExportModal');
        if (modal) modal.hidden = true;
        dragId = null;
        clearTimeout(previewTimer);
        previewTimer = null;
        previewToken += 1;
    }

    /** 담기 모드를 끝낸다 — 담은 것을 버리는 유일한 문이다. */
    function exitCapture() {
        closePreview();
        var bar = $('pptxCaptureBar');
        if (bar) bar.hidden = true;
        picker = null;
        syncBar();
    }

    function makeSlide(kind, label, layout) {
        var blocks = Array.isArray(layout.blocks) ? layout.blocks : [];
        layout.blocks = blocks;
        layout.elements = Array.isArray(layout.elements) ? layout.elements : [];
        return {
            kind: kind,
            label: label,
            layout: layout,
            order: blocks.map(function (b) { return b.id; }),
            picked: new Set(blocks.map(function (b) { return b.id; })),
            // 앞 구역 옆에 서는 구역들. 화면에서 같은 줄이던 것들이 기본값이다 — 처음 뜬 미리보기는 손대기 전의 화면 그대로여야 한다.
            inline: rows.screenRows(blocks)
        };
    }

    function cur() {
        return picker.slides[picker.current];
    }

    var rows = {
        screenRows: function (blocks) { return layoutKit.screenRows(blocks); },
        selectionRows: function (slide) { return layoutKit.selectionRows(slide); },
        placeBlock: function (slide, id, targetId, mode) { layoutKit.placeBlock(slide, id, targetId, mode); }
    };

    function confirm() {
        if (!picker || running) return Promise.resolve(false);
        if (picker.format === 'pdf') return confirmPages();
        var slides = picker.slides.filter(function (s) { return s.picked.size > 0; }).map(function (s) {
            return Object.assign({}, s.layout, { title: s.label, selection: rows.selectionRows(s) });
        });
        if (!slides.length) return Promise.resolve(false);
        var deck = { title: picker.title, slides: slides };
        setRunning(true);
        return download(deck, picker.format).then(function (ok) {
            setRunning(false);
            // 받은 뒤에만 끝낸다 — 서버 거절·저장 거절에 담아 둔 장까지 버리면, 버리는 문은 [취소] 하나라는 약속이 깨진다.
            if (ok) exitCapture();
            return ok;
        });
    }

    // PDF — 남은 쪽을 마저 그려 이 자리에서 묶는다.
    function confirmPages() {
        var title = picker.title;
        var pages = [];
        picker.slides.forEach(function (slide) { slide.pages.forEach(function (page) { pages.push([slide, page]); }); });
        if (!pages.length) return Promise.resolve(false);
        var failed = t('pptx.buildFailed', NAMES.pdf);
        var note = $('pptxExportNote');
        setRunning(true);
        syncCount();
        // 미리보기의 말이 진행을 덮지 않게.
        previewToken += 1;
        return pages.reduce(function (chain, one, i) {
            return chain.then(function (pictures) {
                if (note) note.textContent = t('pdf.drawing', i + 1, pages.length);
                return pictureOf(one[0], one[1]).then(function (picture) { return pictures.concat(picture); });
            });
        }, Promise.resolve([])).then(function (pictures) {
            return shell.pdf.file(pages.map(function (one) { return one[1]; }), pictures, title);
        }).then(function (blob) {
            return save({ uri: title + '.pdf', mimeType: MIMES.pdf, blob: blob }, failed);
        }, function (error) {
            // 만드는 사이 취소했다.
            if (picker) toast(failed + (error && error.message ? ' ' + error.message : ''), 'error');
            return false;
        }).then(function (ok) {
            setRunning(false);
            if (ok) exitCapture();
            else if (picker) {
                syncCount();
                refreshPreview();
            }
            return ok;
        });
    }

    function download(deck, format) {
        var failed = t('pptx.buildFailed', NAMES[format]);
        return callFileTool('ExportReportPptx', { deck: deck }).then(function (read) {
            if (read.failed) {
                if (closeIfRefused(format, read.text)) exitCapture();
                else toast(reasonOf(read) || failed, 'error');
                return false;
            }
            var file = (bodyOf(read) || {}).file;
            if (!file || typeof file.base64 !== 'string') {
                toast(failed, 'error');
                return false;
            }
            return save({ uri: file.name || deck.title + '.' + format, mimeType: MIMES[format], blob: file.base64 }, failed);
        }, function (error) {
            var message = (error && error.message) || '';
            if (closeIfRefused(format, message)) exitCapture();
            else toast(message || failed, 'error');
            return false;
        });
    }

    // ── PPT: 고르는 창 ───────────────────────────────────────────────────────

    function rowId(node) {
        var row = node && node.closest ? node.closest('[data-block-id]') : null;
        return row ? row.dataset.blockId : null;
    }

    function renderList(options) {
        var list = $('pptxExportList');
        if (!list || !picker) return;
        if (picker.format === 'pdf') {
            list.innerHTML = '';
            syncCount();
            return;
        }
        if (!options || options.preview !== false) schedulePreview();
        var slide = cur();
        var byId = {};
        slide.layout.blocks.forEach(function (b) { byId[b.id] = b; });
        var rowNumbers = {};
        rows.selectionRows(slide).forEach(function (row, n) { row.forEach(function (id) { rowNumbers[id] = n + 1; }); });
        list.innerHTML = slide.order.map(function (id) {
            var block = byId[id] || {};
            var kinds = (block.kinds || []).map(function (k) { return KIND_LABEL_KEY[k] ? t(KIND_LABEL_KEY[k]) : null; })
                .filter(Boolean).join('·');
            var picked = slide.picked.has(id);
            // 줄 번호는 지금 배치를 목록에서도 읽을 수 있게 붙인다 — 미리보기에서 옮긴 결과가 여기 보인다.
            var line = rowNumbers[id];
            return '<div class="pptx-export__row' + (picked ? '' : ' is-off') + '" data-block-id="' + escapeHtml(id) + '">'
                + '<input type="checkbox" aria-label="' + escapeHtml(t('pptx.block.include')) + '"' + (picked ? ' checked' : '') + '>'
                + '<span class="pptx-export__line">' + (line ? escapeHtml(t('pptx.block.line', line)) : '−') + '</span>'
                + '<span class="pptx-export__label">' + escapeHtml(block.label || t('pptx.block.unnamed')) + '</span>'
                + '<span class="pptx-export__kinds">' + escapeHtml(kinds) + '</span></div>';
        }).join('');
        syncCount();
    }

    function syncCount() {
        if (!picker) return;
        var btn = $('pptxExportConfirm');
        if (picker.format === 'pdf') {
            if (btn) btn.disabled = running || !picker.slides.length;
            return;
        }
        var slide = cur();
        var count = $('pptxExportCount');
        if (count) count.textContent = t('pptx.block.count', slide.picked.size, slide.order.length);
        if (btn) btn.disabled = !picker.slides.some(function (s) { return s.picked.size > 0; });
    }

    function rowOf(id) {
        var lines = root.querySelectorAll('.pptx-export__row');
        for (var i = 0; i < lines.length; i++) if (lines[i].dataset.blockId === id) return lines[i];
        return null;
    }

    function pick(id, picked) {
        if (!picker || !id) return;
        if (picked) cur().picked.add(id);
        else cur().picked.delete(id);
        // 뺀 줄도 목록에 남는다(다시 넣을 자리를 잃지 않게) — 표시만 바꾸고 다시 그리지 않는다.
        var row = rowOf(id);
        if (row) row.classList.toggle('is-off', !picked);
        syncCount();
        schedulePreview();
    }

    function pickAll(picked) {
        if (!picker) return;
        cur().picked = picked ? new Set(cur().order) : new Set();
        renderList();
    }

    function resetOrder() {
        if (!picker) return;
        var slide = cur();
        slide.order = slide.layout.blocks.map(function (b) { return b.id; });
        slide.inline = rows.screenRows(slide.layout.blocks);
        renderList();
    }

    // ── PPT: 장 목록 ─────────────────────────────────────────────────────────

    function slideName(slide) {
        var key = KIND_PREFIX_KEY[slide.kind];
        return key ? t(key) + ' · ' + slide.label : slide.label;
    }

    function renderSlides() {
        var tabs = $('pptxExportSlides');
        if (!tabs || !picker) return;
        tabs.innerHTML = picker.slides.map(function (slide, i) {
            var current = i === picker.current;
            return '<div class="pptx-export__tab' + (current ? ' is-current' : '') + '" data-slide="' + i + '" role="tab" '
                + 'aria-selected="' + current + '"><span class="pptx-export__tab-num">' + (i + 1) + '</span>'
                + '<span class="pptx-export__tab-label">' + escapeHtml(slideName(slide)) + '</span>'
                + '<button type="button" class="pptx-export__tab-remove" aria-label="' + escapeHtml(t('pptx.slide.remove'))
                + '">&times;</button></div>';
        }).join('');
        syncCount();
    }

    function selectSlide(i) {
        if (!picker || i === picker.current || !picker.slides[i]) return;
        highlight(null, true);
        picker.current = i;
        renderSlides();
        renderList({ preview: false });
        refreshPreview();
    }

    // 마지막 장까지 빼면 보여 줄 것이 없다 — 창을 닫고 담기 줄로 돌려보낸다(담기 모드는 살아 있다).
    function removeSlide(i) {
        if (!picker || !picker.slides[i]) return;
        picker.slides.splice(i, 1);
        picker.current = Math.max(0, Math.min(picker.current > i ? picker.current - 1 : picker.current,
            picker.slides.length - 1));
        syncCaptureBar();
        if (!picker.slides.length) {
            closePreview();
            toast(t('pptx.noSlides'), 'info');
            return;
        }
        renderSlides();
        renderList({ preview: false });
        refreshPreview();
    }

    // 목록의 줄에 얹으면 미리보기의 그 자리에 테두리가 선다 — 이름만 보고 어느 덩어리인지 맞히지 않게. 보고서가 아니라
    // 미리보기에 세우는 이유: 담은 장은 <b>담을 때의</b> 화면이고 사용자는 그 뒤로 다른 화면에 가 있을 수 있다.
    // mouseover 는 줄 안의 조각마다 다시 오므로, 가리키는 구역이 바뀔 때만 다시 그린다.
    var hoverId = null;

    function handleOf(blockId) {
        var handles = root.querySelectorAll('.pptx-export__handle');
        for (var i = 0; i < handles.length; i++) if (handles[i].dataset.blockId === blockId) return handles[i];
        return null;
    }

    function highlight(blockId, force) {
        if (!force && blockId === hoverId) return;
        hoverId = blockId || null;
        if (!root) return;
        var handles = root.querySelectorAll('.pptx-export__handle.is-hover');
        for (var i = 0; i < handles.length; i++) handles[i].classList.remove('is-hover');
        if (!blockId) return;
        var target = handleOf(blockId);
        if (target) target.classList.add('is-hover');
    }

    // ── PPT: 미리보기에서 옮기기 ──────────────────────────────────────────────
    //
    // 자리를 정하는 손잡이는 미리보기 하나다. 목록에는 담을지 말지만 남는다. 끄는 동안 보이는 파란 선이 곧 결과다: 블록의
    // <b>옆</b>(좌우 띠)에 놓으면 그 블록과 한 줄이 되고, <b>위아래</b>에 놓으면 그 블록 앞뒤로 새 줄이 선다. 빈 곳에 놓으면 맨
    // 아래 줄이 된다. 놓는 자리의 단위는 어느 쪽이든 <b>블록 하나</b>다 — 목록이 블록마다 한 줄이라서다.

    function onSlideDragStart(e) {
        var handleNode = e.target.closest && e.target.closest('.pptx-export__handle');
        if (!handleNode) return;
        dragId = handleNode.dataset.blockId;
        handleNode.classList.add('is-dragging');
        if (e.dataTransfer) {
            e.dataTransfer.effectAllowed = 'move';
            // 데이터를 안 실으면 Firefox 는 끌기를 시작하지 않는다.
            try {
                e.dataTransfer.setData('text/plain', dragId);
            } catch (err) {
                // 무시
            }
        }
    }

    function onSlideDragOver(e) {
        if (!dragId) return;
        e.preventDefault();
        if (e.dataTransfer) e.dataTransfer.dropEffect = 'move';
        var target = dropAt(e);
        showDropHint(target);
        var note = $('pptxExportNote');
        if (note) note.textContent = describeDrop(target);
    }

    function onSlideDrop(e) {
        if (!picker || !dragId) return;
        e.preventDefault();
        var target = dropAt(e);
        var moved = dragId;
        dragId = null;
        showDropHint(null);
        if (target) rows.placeBlock(cur(), moved, target.blockId, target.mode);
        renderList();
    }

    /**
     * 지금 포인터가 가리키는 자리 — 어느 블록의 어느 쪽인가. 블록 밖이면 맨 아래. 좌우 띠는 폭의 1/3 로 잡되 너무 좁거나 넓지
     * 않게 가둔다 — 폭 비례로만 잡으면 넓은 카드에서는 가운데가 없어지고, 좁은 카드에서는 옆에 놓기가 사실상 불가능하다.
     */
    function dropAt(e) {
        var handleNode = e.target.closest && e.target.closest('.pptx-export__handle');
        if (!handleNode || handleNode.dataset.blockId === dragId) return { blockId: null, mode: 'end' };
        var rect = handleNode.getBoundingClientRect();
        var band = Math.min(Math.max(rect.width / 3, 16), 90);
        var fromLeft = e.clientX - rect.left;
        var fromRight = rect.right - e.clientX;
        var mode;
        if (fromLeft < band) mode = 'left';
        else if (fromRight < band) mode = 'right';
        else mode = (e.clientY - rect.top) < rect.height / 2 ? 'above' : 'below';
        return { blockId: handleNode.dataset.blockId, mode: mode };
    }

    /** 놓으면 무슨 일이 일어나는지 글로도 말한다 — 파란 선만으로는 "옆" 과 "새 줄" 이 잘 안 갈린다. */
    function describeDrop(target) {
        if (!target) return '';
        if (!target.blockId) return t('pptx.drop.bottom');
        var block = picker ? cur().layout.blocks.filter(function (b) { return b.id === target.blockId; })[0] : null;
        var name = block && block.label ? "'" + block.label.slice(0, 12) + "'" : t('pptx.drop.thisBlock');
        if (target.mode === 'left') return t('pptx.drop.left', name);
        if (target.mode === 'right') return t('pptx.drop.right', name);
        return target.mode === 'above' ? t('pptx.drop.above', name) : t('pptx.drop.below', name);
    }

    function showDropHint(target) {
        var canvas = $('pptxExportSlide');
        var hint = $('pptxExportDrop');
        if (!canvas || !hint) return;
        if (!target) {
            hint.hidden = true;
            return;
        }
        hint.hidden = false;
        if (!target.blockId) {
            // 빈 곳 — 맨 아래에 새 줄이 선다.
            hint.style.left = '4%';
            hint.style.width = '92%';
            hint.style.top = 'calc(100% - 5px)';
            hint.style.height = '3px';
            return;
        }
        var handleNode = handleOf(target.blockId);
        if (!handleNode) return;
        var box = { x: handleNode.offsetLeft, y: handleNode.offsetTop, w: handleNode.offsetWidth, h: handleNode.offsetHeight };
        var side = target.mode === 'left' || target.mode === 'right';
        // 옆에 놓는 막대는 세로로 길게, 새 줄은 가로로 길게 — 모양 자체가 결과를 말한다.
        hint.classList.toggle('pptx-export__drop--side', side);
        hint.style.width = side ? '5px' : box.w + 'px';
        hint.style.height = side ? box.h + 'px' : '5px';
        hint.style.left = (target.mode === 'right' ? box.x + box.w - 2 : box.x - 3) + 'px';
        hint.style.top = (target.mode === 'below' ? box.y + box.h - 2 : box.y - 3) + 'px';
    }

    function setEditing(editing) {
        var modal = root ? root.querySelector('.pptx-export-modal') : null;
        if (modal) modal.classList.toggle('is-editing', editing);
        var edit = $('pptxExportEdit');
        var done = $('pptxExportPreviewOnly');
        if (edit) edit.hidden = editing;
        if (done) done.hidden = !editing;
    }

    function switchEditing(editing) {
        if (!picker) return;
        // 미리보기만 보는 쪽으로 돌아가도 고른 것·옮긴 자리는 그대로 둔다 — 내려받기는 지금 보이는 배치다.
        setEditing(editing);
        highlight(null);
        // 목록이 서고 걷힐 때마다 미리보기 폭이 바뀐다 — 조각의 배율은 그린 때의 폭으로 박혀 있어 다시 그린다.
        refreshPreview();
    }

    // ── PPT: 미리보기 ────────────────────────────────────────────────────────
    //
    // 자리는 서버에 묻는다(PlanReportPptx) — 파일을 만들 때와 같은 코드가 낸 자리에 이미 읽어 둔 요소를 얹어 그린다. 물을 때는
    // 좌표만 보낸다: 고를 때마다 오가는 요청이라 base64 그림까지 실으면 몇 MB 가 왕복한다.

    function schedulePreview() {
        clearTimeout(previewTimer);
        previewTimer = setTimeout(function () { refreshPreview(); }, PREVIEW_DELAY_MS);
    }

    function refreshPreview() {
        if (!picker) return Promise.resolve();
        var token = ++previewToken;
        var slide = cur();
        if (picker.format === 'pdf') return paintPages(slide, token);
        var selection = rows.selectionRows(slide);
        if (!selection.length) {
            paintSlide(null, t('pptx.pickBlock'));
            return Promise.resolve();
        }
        return callFileTool('PlanReportPptx', { slide: planPayload(slide.layout, selection) }).then(function (read) {
            if (token !== previewToken || !picker) return;
            if (read.failed) {
                if (closeIfRefused('pptx', read.text)) exitCapture();
                else paintSlide(null, t('pptx.previewFailed'));
                return;
            }
            var plan = bodyOf(read);
            paintSlide(plan || null, plan ? null : t('pptx.previewFailed'));
        }, function (error) {
            if (closeIfRefused('pptx', (error && error.message) || '')) exitCapture();
            else if (token === previewToken) paintSlide(null, t('pptx.previewFailed'));
        });
    }

    // PDF 의 미리보기는 파일에 들어갈 그 그림이다. 위에서부터 그려지는 대로 선다.
    function paintPages(slide, token) {
        var box = $('pdfPages');
        var note = $('pptxExportNote');
        if (!box) return Promise.resolve();
        box.innerHTML = '';
        box.scrollTop = 0;
        var count = slide.pages.length;
        var papers = slide.pages.map(function (page, i) {
            var paper = document.createElement('div');
            paper.className = 'page-preview__page';
            paper.style.aspectRatio = page.w + ' / ' + page.h;
            paper.setAttribute('aria-label', t('pdf.page', i + 1, count));
            paper.setAttribute('role', 'img');
            box.appendChild(paper);
            return paper;
        });
        return slide.pages.reduce(function (chain, page, i) {
            return chain.then(function () {
                if (token !== previewToken || !picker) return null;
                if (note && !page.picture) note.textContent = t('pdf.drawing', i + 1, count);
                return pictureOf(slide, page).then(function (picture) {
                    if (token !== previewToken) return;
                    var img = document.createElement('img');
                    img.src = picture.jpeg;
                    img.alt = '';
                    img.style.left = page.at.x / page.w * 100 + '%';
                    img.style.top = page.at.y / page.h * 100 + '%';
                    img.style.width = page.box.w * page.scale / page.w * 100 + '%';
                    papers[i].style.backgroundColor = page.doc.ground;
                    papers[i].appendChild(img);
                });
            });
        }, Promise.resolve()).then(function () {
            if (note && token === previewToken) note.textContent = t('pdf.pages', count);
        }, function () {
            if (note && token === previewToken && picker) note.textContent = t('pptx.previewFailed');
        });
    }

    /** 자리를 묻는 데 필요한 것만 — 그림·글·차트 데이터와 구역 이름표는 뺀다(고를 때마다 오가는 요청이다). */
    function planPayload(layout, selection) {
        return {
            width: layout.width,
            height: layout.height,
            blocks: layout.blocks.map(function (b) {
                return { id: b.id, row: b.row, x: b.x, y: b.y, w: b.w, h: b.h, gapBefore: b.gapBefore };
            }),
            selection: selection,
            elements: layout.elements.map(function (e) {
                return {
                    kind: e.kind,
                    x: e.x, y: e.y, w: e.w, h: e.h,
                    blockId: e.blockId,
                    rows: e.rows ? e.rows.map(function (r) { return { y: r.y, h: r.h }; }) : null
                };
            })
        };
    }

    function paintSlide(plan, message) {
        var canvas = $('pptxExportSlide');
        var note = $('pptxExportNote');
        if (!canvas) return;
        canvas.innerHTML = '';
        if (note) note.textContent = message || '';
        if (!plan || !plan.slideWidth) return;

        var layout = picker ? cur().layout : null;
        // 장의 바탕은 화면에서 읽은 색 그대로다 — 앱의 테마가 아니라 보고서의 색이다.
        canvas.style.backgroundColor = (layout && layout.background) || '';
        // 슬라이드 pt → 미리보기 px. 폭 하나로 전부 줄인다(칸 높이는 16:9 라 따라온다).
        var k = canvas.clientWidth / plan.slideWidth;
        var frag = document.createDocumentFragment();
        // 겹친 것은 겹친 대로 — 앞뒤는 파일과 같은 문서 순서(부모 상자 → 그 위의 글·차트)가 정한다. 자리 목록도 그 순서로
        // 오므로, 받은 차례대로 쌓고 그 차례를 z-index 로 박아 둔다.
        var boxes = {};
        var boxOrder = [];
        (plan.placements || []).forEach(function (p, order) {
            var element = layout ? layout.elements[p.index] : null;
            if (!element) return;
            if (element.blockId) {
                if (!boxes[element.blockId]) boxOrder.push(element.blockId);
                grow(boxes, element.blockId, p, k);
            }
            var piece = paint(element, p, k);
            if (!piece) return;
            piece.style.zIndex = String(order + 1);
            frag.appendChild(piece);
        });
        // 블록마다 손잡이 하나. 조각이 아니라 블록을 잡는다 — 옮기는 단위가 블록이라서다.
        boxOrder.forEach(function (blockId) { frag.appendChild(handle(blockId, boxes[blockId])); });
        frag.appendChild(dropHint());
        canvas.appendChild(frag);
        if (note) note.textContent = plan.columns > 1 ? t('pptx.plan.columns', plan.columns) : t('pptx.plan.single');
    }

    /** 블록이 차지한 자리 = 그 블록 조각들을 다 덮는 사각형. 칸이 갈린 블록은 그만큼 넓어진다. */
    function grow(boxes, blockId, placement, k) {
        var x = placement.x * k;
        var y = placement.y * k;
        var box = boxes[blockId];
        if (!box) {
            boxes[blockId] = { x: x, y: y, right: x + placement.w * k, bottom: y + placement.h * k };
            return;
        }
        box.x = Math.min(box.x, x);
        box.y = Math.min(box.y, y);
        box.right = Math.max(box.right, x + placement.w * k);
        box.bottom = Math.max(box.bottom, y + placement.h * k);
    }

    function handle(blockId, box) {
        var node = document.createElement('div');
        node.className = 'pptx-export__handle';
        node.dataset.blockId = blockId;
        node.draggable = true;
        node.title = t('pptx.drag.title');
        node.style.left = box.x + 'px';
        node.style.top = box.y + 'px';
        node.style.width = Math.max(2, box.right - box.x) + 'px';
        node.style.height = Math.max(2, box.bottom - box.y) + 'px';
        return node;
    }

    function dropHint() {
        var node = document.createElement('div');
        node.className = 'pptx-export__drop';
        node.id = 'pptxExportDrop';
        node.hidden = true;
        return node;
    }

    function paint(element, placement, k) {
        var node = document.createElement('div');
        node.className = 'pptx-export__piece';
        node.style.left = placement.x * k + 'px';
        node.style.top = placement.y * k + 'px';
        node.style.width = placement.w * k + 'px';
        node.style.height = placement.h * k + 'px';

        if (element.kind === 'box') {
            if (!element.fill && !element.stroke) return null;
            if (element.fill) node.style.backgroundColor = element.fill;
            if (element.stroke) node.style.border = '1px solid ' + element.stroke;
            if (element.radius) node.style.borderRadius = Math.max(1, element.radius * placement.scale * k) + 'px';
            return node;
        }
        if (element.kind === 'text') {
            var runs = element.runs || [];
            if (!runs.length) return null;
            var first = runs[0];
            node.textContent = runs.map(function (r) { return r.text || ''; }).join('').replace(/\n/g, ' ');
            node.style.fontSize = Math.max(1, (first.fontSize || 14) * placement.scale * k) + 'px';
            node.style.lineHeight = '1.2';
            // 글자색은 화면에서 읽은 그대로다 — 읽지 못한 글은 조각의 기본색(report-actions.css)을 쓴다.
            if (first.color) node.style.color = first.color;
            node.style.fontWeight = first.bold ? '700' : '400';
            node.style.textAlign = element.align || 'left';
            if (!element.wrap) node.style.whiteSpace = 'nowrap';
            return node;
        }
        if (element.image && REPORT_IMAGE_DATA_URL.test(element.image)) {
            var img = document.createElement('img');
            img.src = element.image;
            img.alt = '';
            // 그림은 브라우저가 기본으로 끌 수 있다 — 블록 손잡이 대신 그림이 끌려가면 자리가 안 바뀐다.
            img.draggable = false;
            node.appendChild(img);
            return node;
        }
        if (element.kind === 'chart') {
            // 그림 없이 기본 차트로만 들어가는 자리 — 자리와 크기는 파일과 같다.
            node.classList.add('pptx-export__piece--chart');
            node.textContent = t('pptx.kind.chart');
            return node;
        }
        if (element.kind === 'table') {
            node.classList.add('pptx-export__piece--table');
            return node;
        }
        return null;
    }

    // ── 시작 ────────────────────────────────────────────────────────────────

    // 콘솔 밖에서 열리면(호스트가 없으면) 줄도 없다 — 부를 곳이 없다.
    var parsed = new Promise(function (resolve) {
        if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', function () { resolve(); });
        else resolve();
    });

    function begin(given) {
        host = given;
        return Promise.all([host.ready, parsed]).then(function () { mount(); return true; }, function () { return false; });
    }

    if (!shell) {
        withBar = true;
        begin(take());
        return;
    }

    // ── 콘솔이 시키는 일 ─────────────────────────────────────────────────────

    // 사람이 고르는 창을 거치지 않는다 — 대화에서 시킨 저장이다. 담은 화면은 그대로 두고, 사람이 담아 둔 것이 있으면 그 뒤에 잇는다.
    function makeNow(format, keepAdding) {
        if (picker && picker.format !== format) return Promise.reject(new Error(t('capture.other', NAMES[picker.format])));
        lastSaid = '';
        return (picker ? capture() : startCapture(format)).then(function (added) {
            // 이미 담은 화면이면 담긴 그대로 만든다. 읽지 못했으면 앞서 담은 것만으로 만들지 않는다.
            if (!added && !(picker && lastSaid === t('pptx.alreadyAdded'))) throw new Error(lastSaid || t('pptx.readFailed'));
            var made = { slides: picker.slides.length };
            if (format === 'pdf') made.pages = picker.slides.reduce(function (sum, slide) { return sum + slide.pages.length; }, 0);
            // 만드는 데는 부른 쪽이 기다리는 시간보다 오래 걸릴 수 있고, 저장은 사람의 답을 기다린다.
            if (!keepAdding) confirm();
            return made;
        });
    }

    shell.begin = function (given) {
        withBar = shell.canvas ? given.endpoints().length > 0 : typeof given.callFileTool === 'function';
        var mounted = begin(given);
        var plain = typeof given.callFileTool !== 'function';
        return {
            formatsChanged: function () {
                Object.keys(closed).forEach(function (format) { closed[format] = desk.formats.indexOf(format) < 0; });
                syncBar();
            },
            // 보이는 만큼 — 앱의 frame 은 페이지만큼 길어서, 창 아래쪽에 붙인 줄이 화면 밖에 설 수 있다.
            sight: function (seen) {
                mounted.then(function () {
                    var box = $('qvSight');
                    if (!box) return;
                    box.style.top = seen.top + 'px';
                    box.style.height = seen.height + 'px';
                    box.style.setProperty('--sight-height', seen.height + 'px');
                });
            },
            make: function (format, how) {
                return mounted.then(function (standing) {
                    if (!standing) throw new Error(t('pptx.readFailed'));
                    if (closed[format]) throw new Error(t('download.closed', NAMES[format]));
                    if (stillLoading()) throw new Error(t('download.stillLoading'));
                    // 문서의 원본은 보고서 앱만 제가 들고 있다 — 그 밖의 것은 콘솔이 안다.
                    if (format === 'html') {
                        if (plain || desk.canvas) return { datasets: host.received() };
                        exportHtml();
                        return {};
                    }
                    if (how.now) return makeNow(format, how.add === true);
                    run(format);
                    return {};
                });
            }
        };
    };
})();
