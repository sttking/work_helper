/**
 * Version 내보내기 창 — web_quvi semantic-layer/version/export-import-dialog.js 의 showExport 사본. 다른 것은 셋이다.
 *  - 읽기: quvi REST 대신 ReadVersions 의 view export — agent 가 읽는 것과 같은 도구다.
 *  - 내려받기: frame 은 파일을 저장하지 못한다 — 호스트에 `ui/download-file` 로 넘기면 콘솔이 사람에게 묻고 저장한다. 사람이
 *    물렸으면 아무 말도 하지 않는다.
 *  - 복사 단추는 없다: frame 은 클립보드에 쓸 수 없다. JSON 칸은 읽기 전용 textarea 다 — 앱은 Monaco 를 싣지 않는다(web_quvi 가
 *    Monaco 를 못 띄웠을 때의 칸과 같다).
 */
import { SG } from '../core/sg-ui.js';
import { SG_ICONS } from '../core/sg-icons.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { closeOnBackdrop, closeOnEscape } from '../shared/modal-close.js';
import { downloadFile, DOWNLOAD_DENIED, HOST_FAILED } from '../host.js';

/** 다운로드 파일명에 넣을 수 있게 접는다 — Branch 명의 '/' 등이 경로로 해석되지 않도록. */
function fileSafe(name) {
    if (!name) return '';
    return String(name).trim()
        .replace(/[^A-Za-z0-9._-]+/g, '-')
        .replace(/^-+|-+$/g, '')
        .slice(0, 60);
}

/** 범위마다 저장될 이름 — web_quvi 가 내려받던 이름 그대로. */
export function exportFileName(scope, versionId, label) {
    var prefix = scope === 'GLOBAL' ? 'global-export-' : 'semantic-layer-export-';
    return prefix + (fileSafe(label) || ('v' + versionId)) + '.json';
}

function closeModal(modal) {
    if (!modal) return;
    if (modal._offEscape) modal._offEscape();
    if (modal.parentNode) modal.parentNode.removeChild(modal);
}

function bindClose(modal) {
    var close = function () { closeModal(modal); };
    modal.querySelectorAll('.gie-close-btn').forEach(function (btn) {
        btn.addEventListener('click', close);
    });
    closeOnBackdrop(modal, close);
    modal._offEscape = closeOnEscape(modal, close);
}

export const ExportDialog = {

    /**
     * @param {number} versionId — export 대상. main commit / branch 무관 (도구는 versionId 단위).
     * @param {string} [label] — 사람이 읽는 이름(예: "v3", Branch 명). 제목·파일명에 쓴다. 없으면 versionId.
     */
    show: function (versionId, label) {
        var modal = document.createElement('div');
        modal.className = 'modal modal--app';
        modal.innerHTML =
            '<div class="modal__container modal__container--lg">' +
                '<div class="modal__header">' +
                    '<h3 class="modal__title">' + I18n.t('sl_version.dialog.exportTitle') +
                        (label ? ' &mdash; ' + SG.esc(label) : '') + '</h3>' +
                    '<button type="button" class="modal__close gie-close-btn">&times;</button>' +
                '</div>' +
                '<div class="modal__body">' +
                    '<div class="gie-scope-toggle">' +
                        '<button type="button" class="button button--sm gie-scope-btn" data-scope="SL">Semantic Layer</button>' +
                        '<button type="button" class="button button--sm gie-scope-btn" data-scope="GLOBAL">Global</button>' +
                    '</div>' +
                    '<div class="gie-export-content">' + Loading.html({ center: true }) + '</div>' +
                '</div>' +
                '<div class="modal__footer">' +
                    '<div class="modal__footer-right">' +
                        '<button type="button" class="button button--dark button--sm gie-close-btn" title="' + I18n.t('semantic_layer.common.close') + '">' + SG_ICONS.x + '</button>' +
                        '<button type="button" class="button button--primary button--sm gie-download-btn" disabled title="' + I18n.t('sl_version.dialog.download') + '">' + SG_ICONS.download + '</button>' +
                    '</div>' +
                '</div>' +
            '</div>';

        document.body.appendChild(modal);
        bindClose(modal);

        var contentEl = modal.querySelector('.gie-export-content');
        var downloadBtn = modal.querySelector('.gie-download-btn');
        var scopeBtns = modal.querySelectorAll('.gie-scope-btn');
        var currentJson = null;
        var currentScope = 'SL';
        var saving = false;

        function highlightScope(scope) {
            scopeBtns.forEach(function (btn) {
                var active = btn.dataset.scope === scope;
                btn.classList.toggle('button--primary', active);
                btn.classList.toggle('button--dark', !active);
            });
        }

        function syncDownload() {
            downloadBtn.disabled = currentJson == null || saving;
        }

        function load(scope) {
            currentScope = scope;
            currentJson = null;
            highlightScope(scope);
            syncDownload();
            Loading.into(contentEl, { center: true });
            SemanticLayerAPI.exportVersion(versionId, scope).then(function (data) {
                // 그 사이 다른 범위를 눌렀거나 닫았으면 이 응답은 버린다 — 늦게 온 쪽이 칸을 덮어쓴다.
                if (currentScope !== scope || !modal.parentNode) return;
                currentJson = JSON.stringify(data, null, 2);
                contentEl.innerHTML = '<textarea readonly class="gie-export-textarea">' + SG.esc(currentJson) + '</textarea>';
                syncDownload();
            }).catch(function (err) {
                if (currentScope !== scope) return;
                contentEl.innerHTML = Loading.failHtml(err.message, { center: true });
            });
        }

        downloadBtn.addEventListener('click', function () {
            if (currentJson == null || saving) return;
            // 묻는 동안 또 누르면 호스트가 거절한다 — 그 사이 단추를 잠근다.
            saving = true;
            syncDownload();
            downloadFile(exportFileName(currentScope, versionId, label), 'application/json', currentJson).catch(function (err) {
                // 사람이 물렸거나(DENIED) 콘솔이 저장하지 못한 까닭을 이미 말했다(HOST_FAILED) — 같은 말을 두 번 하지 않는다.
                if (err && (err.code === DOWNLOAD_DENIED || err.code === HOST_FAILED)) return;
                SemanticUtils.showAlert(I18n.t('sl_version.dialog.downloadFailed', err && err.message), 'error');
            }).then(function () {
                saving = false;
                syncDownload();
            });
        });

        scopeBtns.forEach(function (btn) {
            btn.addEventListener('click', function () {
                if (btn.dataset.scope !== currentScope) load(btn.dataset.scope);
            });
        });

        load('SL');
    }
};
