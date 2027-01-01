package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.starterquestion.StarterQuestionBoardDto;
import com.daquv.quvi.dto.starterquestion.StarterQuestionGoldCasesDto;
import com.daquv.quvi.dto.starterquestion.UtteranceReviewDto;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Starter Question 저작 — Universe 화면의 행에서 열리는 표면.
 *
 * <p>경로가 Universe 아래인 것은 문항이 Universe 의 것이기 때문이고, {@code chat} 밖인 것은 저작이 채널과
 * 무관하기 때문이다 — 브라우저 채널이 꺼진 배포에는 읽는 표면이 없고 이 표면만 남는다.
 *
 * <p><b>읽기도 게이트를 지난다.</b> System Admin 도 예외가 아니다({@link UniverseScopeGuard} 의 내용물
 * 게이트에는 우회가 없다) — 남의 Universe 문항을 고치려면 그 Universe 로 서야 한다. 그래서 이 컨트롤러는
 * {@code UniverseController} 와 같은 경로 아래 있으면서도 다른 판정을 쓴다: 그쪽은 Universe 의 정체를
 * 다루고 여기는 Universe 가 담은 고객 데이터를 다룬다.
 */
@Slf4j
@RestController
@RequestMapping("/universes/{universeId}/starter-questions")
@RequiredArgsConstructor
public class StarterQuestionAuthoringController {

    private final StarterQuestionService starterQuestionService;
    private final StarterQuestionAuthoringViewService viewService;
    private final UniverseScopeGuard scopeGuard;

    @GetMapping
    public ResponseEntity<SuccessResponse<StarterQuestionBoardDto>> board(
            @PathVariable Long universeId) {
        // 쓰는 화면의 읽기다 — 모두가 읽는 것은 chat 의 Starter Question 목록이고, 이 판(고른 고객 질문·후보)은 Universe 의 일을
        // 하고 읽는 사람의 것이다. /universes/** 의 넓은 읽기 문은 Universe 목록 화면들을 위한 것이라(Access Admin 도 지난다) 다시 좁힌다.
        AuthContext.requireCurationReader();
        scopeGuard.requireUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(viewService.board(universeId)));
    }

    /** 쪽 크기의 기본값·상한은 서비스가 정한다 — 여기서 defaultValue 를 쓰면 채널마다 갈린다. */
    @GetMapping("/gold-cases")
    public ResponseEntity<SuccessResponse<StarterQuestionGoldCasesDto>> goldCases(
            @PathVariable Long universeId,
            @RequestParam(required = false) Integer offset,
            @RequestParam(required = false) Integer limit) {
        AuthContext.requireCurationReader();
        scopeGuard.requireUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(
                viewService.goldCases(universeId, offset, limit)));
    }

    /** 고정 문항 아래에 통과한 gold 를 몇 칸 뽑을지. 0 은 끈다. */
    @PostMapping("/gold-draw")
    public ResponseEntity<SuccessResponse<Void>> saveGoldDraw(@PathVariable Long universeId,
            @RequestBody Map<String, Integer> body) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.saveGoldDraw(universeId, body.get("count"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @GetMapping("/utterance-draw/review")
    public ResponseEntity<SuccessResponse<UtteranceReviewDto>> reviewUtteranceDraw(@PathVariable Long universeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        scopeGuard.requireUniverse(universeId);
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        return ResponseEntity.ok(SuccessResponse.success(viewService.review(universeId, from, to)));
    }

    @PostMapping("/utterance-draw/decide")
    public ResponseEntity<SuccessResponse<Void>> decideUtterance(@PathVariable Long universeId,
            @RequestBody Map<String, Object> body) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        @SuppressWarnings("unchecked")
        Map<String, String> checks = body.get("checks") instanceof Map<?, ?> m ? (Map<String, String>) m : Map.of();
        starterQuestionService.decideCandidate(universeId, String.valueOf(body.get("id")),
                "APPROVE".equals(body.get("decision")), checks,
                body.get("comment") == null ? null : String.valueOf(body.get("comment")));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/utterance-draw/reconsider")
    public ResponseEntity<SuccessResponse<Void>> reconsiderUtterance(@PathVariable Long universeId,
            @RequestBody Map<String, String> body) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.reconsiderCandidate(universeId, body.get("id"), body.get("comment"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/utterance-draw/schedule")
    public ResponseEntity<SuccessResponse<Void>> saveUtteranceSchedule(@PathVariable Long universeId,
            @RequestBody UtteranceReviewDto.Schedule body) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.saveSchedule(universeId, new UtteranceDrawStore.Schedule(
                body.windows() == null ? List.of() : body.windows().stream()
                        .map(w -> new UtteranceDrawStore.Window(new TreeSet<>(w.days()), w.from(), w.to()))
                        .toList(), body.intervalHours(), body.maxVerifications()));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/utterance-draw/examples")
    public ResponseEntity<SuccessResponse<Void>> saveUtteranceExamples(@PathVariable Long universeId,
            @RequestBody Map<String, List<String>> body) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.saveExamples(universeId, body.get("examples"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/utterance-draw/excluded-users")
    public ResponseEntity<SuccessResponse<Void>> saveExcludedUsers(@PathVariable Long universeId,
            @RequestBody Map<String, List<String>> body) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.saveExcludedUsers(universeId, body.get("userIds"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/utterance-draw/judgement-eval")
    public ResponseEntity<SuccessResponse<Void>> evaluateJudgement(@PathVariable Long universeId,
            @RequestBody Map<String, String> body) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.evaluateJudgement(universeId, body.get("id"), body.get("verdict"), body.get("comment"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/utterance-draw")
    public ResponseEntity<SuccessResponse<Void>> saveUtteranceDraw(@PathVariable Long universeId,
            @RequestBody Map<String, Integer> body) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.saveUtteranceDraw(universeId, body.get("simple"), body.get("compound"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<Void>> add(@PathVariable Long universeId,
            @RequestBody Map<String, String> body) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.add(universeId, body.get("question"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /** gold 가 뒷받침하는 문구는 서비스가 거절한다 — 그 문구는 gold 가 merge 로 바뀔 때 따라 바뀐다. */
    @PostMapping("/{starterQuestionId}")
    public ResponseEntity<SuccessResponse<Void>> edit(@PathVariable Long universeId,
            @PathVariable Long starterQuestionId, @RequestBody Map<String, String> body) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.edit(universeId, starterQuestionId, body.get("question"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/{starterQuestionId}/move-up")
    public ResponseEntity<SuccessResponse<Void>> moveUp(@PathVariable Long universeId,
            @PathVariable Long starterQuestionId) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.moveUp(starterQuestionId);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/{starterQuestionId}/move-down")
    public ResponseEntity<SuccessResponse<Void>> moveDown(@PathVariable Long universeId,
            @PathVariable Long starterQuestionId) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.moveDown(starterQuestionId);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /** 내림과 삭제는 다른 연산이다 — 내려도 본문은 남는다(계절·행사 문항은 내렸다 다시 올린다). */
    @PostMapping("/{starterQuestionId}/show")
    public ResponseEntity<SuccessResponse<Void>> show(@PathVariable Long universeId,
            @PathVariable Long starterQuestionId) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.setActive(starterQuestionId, true);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/{starterQuestionId}/hide")
    public ResponseEntity<SuccessResponse<Void>> hide(@PathVariable Long universeId,
            @PathVariable Long starterQuestionId) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.setActive(starterQuestionId, false);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/{starterQuestionId}/delete")
    public ResponseEntity<SuccessResponse<Void>> delete(@PathVariable Long universeId,
            @PathVariable Long starterQuestionId) {
        AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        scopeGuard.requireUniverse(universeId);
        starterQuestionService.delete(starterQuestionId);
        return ResponseEntity.ok(SuccessResponse.success());
    }
}
