package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.agent.tool.dto.StarterQuestionViewArgs;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.dto.starterquestion.StarterQuestionGoldCasesDto;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;

/**
 * ReadStarterQuestions area starterQuestions view goldCases — Starter Questions 화면이 문항을 가져오는 Gold case 목록을 같은 service 로.
 * 쪽 크기의 기본값·상한은 service 가 정한다.
 */
public class StarterQuestionGoldCasesView implements SettingAreaPart {

    static final String VIEW = "goldCases";

    private final StarterQuestionAuthoringViewService viewService;

    public StarterQuestionGoldCasesView(StarterQuestionAuthoringViewService viewService) {
        this.viewService = viewService;
    }

    @Override
    public String area() {
        return "starterQuestions";
    }

    @Override
    public List<SettingAction> views() {
        return List.of(new SettingAction(VIEW, "The Gold cases whose question can be added as a Starter Question "
                + "(EditStarterQuestions op add with that question as its wording), in number order, one page: total, "
                + "skip (where this page starts), limit and cases, each with evalCaseId, displayNo, question, "
                + "lastRunPassed (null: no verdict yet, not a failure) and alreadyAdded (a Starter Question already has "
                + "this wording; adding it again is refused). When skip plus limit is below total, more remain.",
                List.of(SettingField.of("skip", "integer").note("The previous page's skip plus its limit; default 0"),
                        SettingField.of("limit", "integer").note("Default 20, at most 100"))));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        StarterQuestionViewArgs args = ReadToolResponse.bind(filters, StarterQuestionViewArgs.class);
        return ReadToolResponse.read(view, offset, () -> {
            StarterQuestionGoldCasesDto page = viewService.goldCases(universeId, args.skip(), args.limit());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("total", page.total());
            // 요청한 자리가 아니라 service 가 내준 자리다 — 끝을 넘겨 물으면 당겨진다.
            out.put("skip", page.offset());
            out.put("limit", page.limit());
            out.put("cases", page.cases());
            return out;
        });
    }
}
