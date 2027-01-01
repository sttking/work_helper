package com.daquv.quvi.dto.report;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 한 사람의 보고서 폴더 전부. 저장된 JSON 이 그대로 이 모양이다 — 읽고 고쳐 쓰는 칸이 하나라
 * 화면도 매번 전부를 받는다(부분 갱신 응답을 따로 두면 두 모양을 맞춰야 한다).
 *
 * <p>계약: {@code folders} 는 사람이 정한 순서(손대기 전에는 만든 순서), {@code assign} 은 보고서
 * id(문자열)→폴더 id. 폴더에 넣지 않은 보고서는 {@code assign} 에 아예 없다. {@code order} 는 사람이
 * 끌어서 정한 보고서 순서 — 무리를 가로지르는 한 줄이고, 여기 없는 보고서(아직 옮긴 적 없는 새
 * 보고서)는 자기 무리의 맨 앞에 서버가 준 순서대로 선다.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReportFolderView {
    private List<ReportFolderDto> folders = new ArrayList<>();
    private Map<String, String> assign = new LinkedHashMap<>();
    private List<Long> order = new ArrayList<>();
}
