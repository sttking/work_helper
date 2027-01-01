// web_quvi chat-js/chat/db-sources.js 를 옮긴 것. quring의 데이터는 대화에 붙은 quvi-data 하나에서 온다 — quvi-data 는 DB 소스
// 목록을 내지 않아(어느 DB 에서 돌지는 quvi-data 가 Semantic Layer 로 정한다) 소스는 그 하나뿐이고 고를 것이 없다.

export interface DbSource {
  universeSourceId: number;
  name: string;
}

/** 대화의 quvi. 답의 항목·미리보기·편집기에서 돌린 문장이 모두 이것을 든다. */
export const QUVI_DATA_SOURCE = 0;

const sources: DbSource[] = [{ universeSourceId: QUVI_DATA_SOURCE, name: '' }];
let activeId: number | null = QUVI_DATA_SOURCE;

export const DbSources = {
  ensureLoaded(): Promise<DbSource[]> {
    return Promise.resolve(sources);
  },

  list(): DbSource[] {
    return sources;
  },

  /** 소스가 하나뿐이라 고를 것이 없다 — 화면이 선택 컨트롤을 띄우지 않는다. */
  isMultiSource(): boolean {
    return sources.length > 1;
  },

  activeId(): number | null {
    return activeId;
  },

  setActive(universeSourceId: number | string | null | undefined): void {
    activeId = universeSourceId == null ? null : Number(universeSourceId);
  },

  byId(universeSourceId: number | string | null | undefined): DbSource | null {
    if (universeSourceId == null) return null;
    return sources.find((s) => String(s.universeSourceId) === String(universeSourceId)) || null;
  },

  active(): DbSource | null {
    return this.byId(activeId);
  },

  labelOf(universeSourceId: number | string | null | undefined): string {
    const source = this.byId(universeSourceId);
    if (source) return source.name;
    return universeSourceId == null ? '' : `source ${universeSourceId}`;
  },
};
