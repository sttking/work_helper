// web_quvi chat-js/chat/db-export.js 를 옮긴 것 — 지금 본문에 떠 있는 것을 CSV/xlsx 파일로 내려받는다. 본문의 주인은 셋 중 하나다:
// 테이블 미리보기, 편집기에서 돌린 SQL 결과, 답의 SQL 항목. 그래서 이 버튼도 지금 주인을 보고 부를 도구를 고른다 — 화면에 보이는 표가
// 그대로 파일이 되어야 한다.
//
// 파일은 quvi-data 가 만든다. 화면에 온 300행으로 만들면 "전체 데이터"가 아니고, 페이지를 이어 붙이면 조회 비용이 늘고 경계에서 행이
// 겹치거나 빠진다. 그래서 화면 도구(ExportQuery·ExportAnswerItem)가 MCP 의 자원(resource_link)을 내고, agent 가 같은
// 사람의 토큰으로 그 자원을 읽어 파일로 흘린다 — QUVI 로그인 링크가 아니다.
//
// 테이블은 지금 걸린 필터·정렬을 그대로 실어 보낸다 — 화면에서 걸러 놓고 내려받았는데 파일은 전체인 상황이 가장 헷갈린다. SQL 결과는
// 실행했던 SQL 을 그대로 보내고 quvi-data 가 다시 실행한다(편집기에 지금 적힌 문장이 아니라 실행했던 그것). 상한에 걸리면 파일명에 그
// 사실이 남는다. 답의 항목은 그 항목의 자리로 받는다 — 물은 사람은 자기 행을, 다른 사람은 그 사람의 Access Rule·Masking 으로 다시 돈
// 행을 받는다. 그 도구가 없는 quvi 에서는 항목의 링크(`downloads`)로 연다.
//
// 답의 항목을 받는 것은 조회다 — 내려받기를 조회로 세는 Universe 는 파일을 받기 전에 조회 목적을 묻고(web_quvi downloadStored),
// 조회한 뒤에 선언하는 Universe 라면 받은 뒤 선언 대기 건수를 다시 읽는다. 테이블 미리보기·편집기 결과의 파일은 묻지 않는다(quvi
// REST 도 묻지 않는다).
import { saveBlob } from '../../host/saveBlob';
import { t } from '../../i18n';
import { showAlert } from '../../components/Toast';
import type { Saved } from '../../screen/downloads';
import { DataError, screenFile } from './data-api';
import type { Downloads, ResultRef } from './db-table-view';
import { DbTableView } from './db-table-view';
import { InquiryPurpose } from './inquiry-purpose';
import { ChatState } from './state';
import { notify } from './store';
import { ROLE } from './tool-roles';

export const FORMATS = [
  { format: 'csv', label: 'CSV', icon: 'file' },
  { format: 'xlsx', label: 'Excel (xlsx)', icon: 'table' },
] as const;

export const EXPORT_QUERY = ROLE.exportSql;
export const EXPORT_ANSWER_ITEM = ROLE.exportAnswerItem;

// 서버가 확장자 바로 앞에 붙이는 `_first<상한>` 만 잘림 표시다 — 파일명 앞부분은 테이블 이름이라 `_first` 를 아무 데서나 찾으면
// `user_first_login` 같은 테이블의 완전한 파일도 잘렸다고 한다.
const TRUNCATED_NAME = /_first\d+\.[a-z0-9]+$/i;

/** 링크 묶음 — quvi-data 가 `{links: {csv, xlsx}}` 로 싣든 형식 → 주소로 싣든 그 형식의 주소. */
export function linkOf(downloads: Downloads | null | undefined, format: string): string | null {
  if (!downloads || typeof downloads !== 'object') return null;
  const links = (downloads as unknown as { links?: Record<string, unknown> }).links ?? downloads;
  const href = (links as Record<string, unknown>)[format];
  return typeof href === 'string' && href !== '' ? href : null;
}

export const DbExport = {
  running: false,
  /** 이 quvi-data 에 ExportAnswerItem 이 없다고 들었다 — 그 뒤 답의 항목은 항목의 링크로 연다. */
  answerToolAbsent: false,

  /** 지금 본문의 주인 — 받을 것이 없으면 null. */
  target(): 'item' | 'query' | null {
    if (DbTableView.resultRef) return 'item';
    if (DbTableView.querySql) return 'query';
    return null;
  },

  /** 메뉴에 설 형식 — 답의 항목을 링크로만 받을 수 있으면 링크가 있는 형식만. */
  formats(): (typeof FORMATS)[number][] {
    const ref = DbTableView.resultRef;
    if (ref && this.answerToolAbsent) return FORMATS.filter((f) => linkOf(ref.downloads, f.format));
    return [...FORMATS];
  },

  /** `refused` 만 그 사유를 화면이 이미 알렸거나 사람이 취소한 것이다. */
  async download(format: string): Promise<Saved> {
    if (this.running) return 'busy';
    const ref = DbTableView.resultRef;
    if (ref) {
      return this.downloadStored(ref, format);
    }
    const sql = DbTableView.querySql;
    const sessionId = ChatState.currentSessionId;
    if (!sql || !sessionId) return 'nothing';
    this.setRunning(true);
    // SQL 결과는 quvi-data 가 쿼리를 다시 돌린다 — 시간이 걸리는 이유를 미리 말해 준다.
    showAlert(t('chat_db.export.buildingQuery'), 'info');
    try {
      const file = await screenFile(sessionId, EXPORT_QUERY, { sql, format });
      this.save(file.blob, file.filename || `sql_result.${format}`);
      return 'saved';
    } catch (error) {
      // 권한(Access Rule) 거부·지원하지 않는 연결·SELECT-only 거부는 장애가 아니라 quvi-data 가 의도한 응답 — 사유를 그대로 보여준다.
      showAlert(error instanceof DataError && error.message ? error.message : t('chat_db.export.failed'), 'error');
      return 'refused';
    } finally {
      this.setRunning(false);
    }
  },

  async downloadStored(ref: ResultRef, format: string): Promise<Saved> {
    const sessionId = ChatState.currentSessionId;
    const link = linkOf(ref.downloads, format);
    // 묻지 않는 Universe 에서는 기다리지 않는다 — 링크로 여는 길은 누른 손짓 안에서 열어야 새 창이 막히지 않는다.
    if (InquiryPurpose.gatesOutput() && !await InquiryPurpose.beforeOutput()) return 'refused';
    if (this.answerToolAbsent || !sessionId) {
      return this.openLink(link);
    }
    this.setRunning(true);
    try {
      const file = await screenFile(sessionId, EXPORT_ANSWER_ITEM, { node: ref.node, table: ref.table, format },
        ref.workflowId);
      this.save(file.blob, file.filename || `sql_result.${format}`);
      InquiryPurpose.afterOutput();
      return 'saved';
    } catch (error) {
      if (error instanceof DataError && error.code === 'data.notFound') {
        // 화면 도구를 꺼 둔 배포 — 그 항목에 quvi-data 가 실어 준 링크로 연다(받는 것은 QUVI 가 한다).
        this.answerToolAbsent = true;
        notify();
        return this.openLink(link);
      }
      // 목적이 없어 거절된 받기일 수 있다 — 정책을 다시 읽어 목적이 없으면 창을 연다(web_quvi afterTurnError). 사유는 그대로 보인다.
      void InquiryPurpose.afterTurnError();
      showAlert(error instanceof DataError && error.message ? error.message : t('chat_db.export.failed'), 'error');
      return 'refused';
    } finally {
      this.setRunning(false);
    }
  },

  openLink(link: string | null): Saved {
    if (!link) return 'nothing';
    // noopener 로 연 창은 막혔어도 열렸어도 null 이다 — 열렸다고 말하지 않는다.
    window.open(link, '_blank', 'noopener');
    InquiryPurpose.afterOutput();
    return 'opened';
  },

  save(blob: Blob, filename: string): void {
    saveBlob(blob, filename);
    // 상한에 걸린 파일은 quvi-data 가 파일명으로 알려준다 — 잘린 파일을 전체로 믿는 것이 가장 위험하다.
    if (TRUNCATED_NAME.test(filename)) showAlert(t('chat_db.export.truncated', { 0: filename }), 'warning');
  },

  setRunning(running: boolean): void {
    this.running = running;
    notify();
  },
};
