package com.daquv.quvi.service.inquirypurpose;

import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeChoiceDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeInquiryDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeOption;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposePolicy;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeQuestionDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeTiming;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeUndeclaredDto;
import com.daquv.quvi.entity.InquiryPurposeChoice;
import com.daquv.quvi.entity.InquiryPurposeInquiry;
import com.daquv.quvi.entity.InquiryPurposeInquiryKind;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.InquiryPurposeChoiceRepository;
import com.daquv.quvi.repository.InquiryPurposeInquiryRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.workflow.WorkflowService;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.PageBounds;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/** 조회 목적 — Universe 설정, 사람이 고른 기록, 질문 입구의 검사. */
@Slf4j
@Service
@RequiredArgsConstructor
public class InquiryPurposeService implements InquiryPurposeGate {

    public static final int MAX_OPTIONS = 30;
    public static final int MAX_REASON_LENGTH = 500;
    public static final int MAX_NAME_LENGTH = 200;
    public static final int EXPORT_MAX_CHOICES = 5000;
    private static final int PAGE_MAX = 200;
    // 칸(VARCHAR(4000))은 byte 로 잰다 — 바이트 길이 의미의 DBMS 에서 한글 이름은 한 글자에 3바이트다.
    private static final int MAX_OPTIONS_JSON_BYTES = 4000;
    private static final int QUESTION_PREVIEW = 200;
    public static final int MAX_DECLARED_KEYS = 500;
    private static final int MAX_UNDECLARED_WINDOW = 5000;
    private static final String KIND_QUESTION = "QUESTION";
    // 조회마다 받는 Universe 에서 화면이 방금 쓴 줄을 그 조회가 가져가는 창 — 이보다 오래 안 쓰인 줄은 그 조회의 것이 아니다.
    private static final Duration UNUSED_LINE_WINDOW = Duration.ofMinutes(10);
    private static final String KEY_QUESTION = "Q:";
    private static final String KEY_INQUIRY = "I:";
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_\\-]{1,50}");
    private static final Pattern ATTRIBUTE = Pattern.compile(RequestAttributes.NAME);
    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final UniverseConfigRepository universeConfigRepository;
    private final InquiryPurposeChoiceRepository choiceRepository;
    private final InquiryPurposeInquiryRepository inquiryRepository;
    private final WorkflowRepository workflowRepository;
    private final TextStoreService textStoreService;
    private final SettingService settingService;

    @Transactional(readOnly = true)
    public InquiryPurposePolicy policyOf(Long universeId) {
        if (universeId == null) {
            return InquiryPurposePolicy.off();
        }
        return universeConfigRepository.findById(universeId).map(InquiryPurposeService::read)
                .orElse(InquiryPurposePolicy.off());
    }

    @Override
    @Transactional(readOnly = true)
    public InquiryPurposePolicy policyForUser(String userId) {
        return policyOf(settingService.universeIdOf(userId));
    }

    /** 켜면서 목록이 비면 거절한다 — 고를 것이 없는 창은 아무도 질문하지 못하게 한다. */
    @Transactional
    public InquiryPurposePolicy writePolicy(Long universeId, InquiryPurposePolicy incoming) {
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Universe 에 선 사람만 조회 목적을 설정할 수 있습니다.");
        }
        InquiryPurposePolicy policy = validate(incoming);
        String options = optionsJson(policy.options());
        String attribute = InquiryPurposePolicy.DEFAULT_ATTRIBUTE.equals(policy.attributeName())
                ? null : policy.attributeName();
        universeConfigRepository.editRow(universeId, row -> {
            row.setInquiryPurposeEnabled(policy.enabled() ? Boolean.TRUE : null);
            row.setInquiryPurposeAllowChange(policy.allowChange() ? null : Boolean.FALSE);
            row.setInquiryPurposeOptions(policy.options().isEmpty() ? null : options);
            row.setInquiryPurposeAttribute(attribute);
            row.setInquiryPurposeTiming(policy.timing() == InquiryPurposeTiming.AT_LOGIN ? null : policy.timing().name());
            row.setInquiryPurposeCountOutputs(policy.countOutputs() ? Boolean.TRUE : null);
        });
        return policy;
    }

    /**
     * {@link #choose} 가 지금 거절할 고르기면 같은 거절로 던지고, 아니면 고를 목적 — 아무것도 쓰지 않는다. 고르기 전에 사람에게 물을
     * 때, 답해도 쓰이지 않을 물음을 내지 않으려고 쓴다.
     */
    @Transactional(readOnly = true)
    public InquiryPurposeOption checkChoice(String userId, String code, String reason) {
        InquiryPurposePolicy policy = policyForUser(userId);
        if (!policy.enabled()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이 Universe 는 조회 목적을 받지 않습니다.");
        }
        InquiryPurposeOption option = policy.option(code);
        if (option == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "목록에 없는 조회 목적입니다.");
        }
        keptReason(option, reason);
        return option;
    }

    /** 사람이 목적을 고른다 — 고를 때마다 한 줄이다. 사유를 받지 않는 목적에 온 사유는 버린다. */
    @Transactional
    public InquiryPurposeChoiceDto choose(String userId, String code, String reason) {
        Long universeId = settingService.universeIdOf(userId);
        InquiryPurposePolicy policy = policyOf(universeId);
        if (!policy.enabled()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이 Universe 는 조회 목적을 받지 않습니다.");
        }
        InquiryPurposeOption option = policy.option(code);
        if (option == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "목록에 없는 조회 목적입니다.");
        }
        String kept = keptReason(option, reason);
        InquiryPurposeChoice saved = choiceRepository.save(newChoice(universeId, userId, option, kept));
        return InquiryPurposeChoiceDto.of(saved, 0L, null).withAttributes(policy);
    }

    @Override
    @Transactional
    public Long admit(String userId, RequestAttributes attributes) {
        Admitted admitted = admitting(userId, attributes);
        return admitted == null ? null : admitted.choiceId();
    }

    @Override
    @Transactional
    public Long admitExecuteSql(String userId, RequestAttributes attributes, boolean recorded) {
        if (!recorded) {
            // quvi-data 자신의 Orchestrator 가 사람의 turn 안에서 부른 것 — 그 turn 이 이미 받은 조회라 같은 판정만 하고 줄은 더하지 않는다.
            judgeOnly(userId, attributes);
            return null;
        }
        Admitted admitted = admitting(userId, attributes);
        if (admitted == null) {
            return null;
        }
        saveInquiry(admitted, userId, InquiryPurposeInquiryKind.EXECUTE_SQL, null, null, null);
        return admitted.choiceId();
    }

    @Override
    @Transactional(readOnly = true)
    public Long admitDelegated(String userId, RequestAttributes attributes, String delegatingWorkflowId) {
        // 맡긴 turn 이 이미 받은 조회다 — admit 처럼 줄을 찾거나 쓰면, 조회마다 받는 Universe 에서는 그 turn 이 방금 가져간 줄 대신
        // 사람이 고르지 않은 새 줄이 생긴다.
        if (!judgeOnly(userId, attributes) || delegatingWorkflowId == null) {
            return null;
        }
        return workflowRepository.findByWorkflowId(delegatingWorkflowId)
                .filter(w -> userId != null && userId.equals(w.getUserId()))
                .map(Workflow::getInquiryPurposeChoiceId)
                .orElse(null);
    }

    // 판정만 한다 — 줄은 찾지도 쓰지도 않는다. 판정할 것이 있었으면(목적을 받고 나중에 선언하지 않는 Universe) 참.
    private boolean judgeOnly(String userId, RequestAttributes attributes) {
        InquiryPurposePolicy policy = policyForUser(userId);
        if (!policy.enabled() || policy.timing() == InquiryPurposeTiming.AFTER_THE_FACT) {
            return false;
        }
        carriedPurpose(policy, attributes);
        return true;
    }

    @Override
    @Transactional
    public void admitOutput(String userId, RequestAttributes attributes, String workflowId, int resultIndex,
                            String fileFormat) {
        if (userId == null) {
            return;
        }
        InquiryPurposePolicy policy = policyForUser(userId);
        if (!policy.enabled() || !policy.countOutputs()) {
            return;
        }
        Admitted admitted = admitting(userId, attributes);
        if (admitted != null) {
            saveInquiry(admitted, userId, InquiryPurposeInquiryKind.DOWNLOAD, workflowId, resultIndex, fileFormat);
        }
    }

    private record Admitted(Long universeId, Long choiceId) {}

    // 목적을 받지 않는 Universe 는 null.
    private Admitted admitting(String userId, RequestAttributes attributes) {
        Long universeId = settingService.universeIdOf(userId);
        InquiryPurposePolicy policy = policyOf(universeId);
        if (!policy.enabled()) {
            return null;
        }
        Carried carried;
        try {
            carried = carriedPurpose(policy, attributes);
        } catch (BusinessException e) {
            // 나중에 선언하는 Universe 는 거절하지 않는다 — 목적이 없거나 맞지 않게 온 조회는 선언 없이 받는다.
            if (policy.timing() == InquiryPurposeTiming.AFTER_THE_FACT) {
                return new Admitted(universeId, InquiryPurposeGate.UNDECLARED);
            }
            throw e;
        }
        InquiryPurposeOption option = carried.option();
        String reason = carried.reason();
        if (policy.timing() == InquiryPurposeTiming.AT_LOGIN) {
            // 같은 날 같은 목적·사유로 고른 줄이 있으면 그 아래에 묻는다 — 화면에서 고른 사람은 방금 고른 그 줄이고, 목적을 실어 오는
            // 호출은 질문마다 줄을 만들지 않는다.
            LocalDateTime today = LocalDate.now().atStartOfDay();
            List<InquiryPurposeChoice> same = choiceRepository.findSame(universeId, userId, option.code(), reason, today,
                    PageRequest.of(0, 1));
            if (!same.isEmpty()) {
                return new Admitted(universeId, same.get(0).getId());
            }
        } else {
            // 조회마다 받는 Universe 는 조회마다 자기 줄이다 — 같은 날의 줄을 가져가지 않고, 화면이 방금 쓴 아직 아무 조회도 가리키지 않는
            // 줄만 가져간다.
            List<InquiryPurposeChoice> unused = choiceRepository.findUnused(universeId, userId, option.code(), reason,
                    LocalDateTime.now().minus(UNUSED_LINE_WINDOW), PageRequest.of(0, 1));
            if (!unused.isEmpty()) {
                return new Admitted(universeId, unused.get(0).getId());
            }
        }
        return new Admitted(universeId, choiceRepository.save(newChoice(universeId, userId, option, reason)).getId());
    }

    private record Carried(InquiryPurposeOption option, String reason) {}

    private static Carried carriedPurpose(InquiryPurposePolicy policy, RequestAttributes attributes) {
        RequestAttributes carried = attributes != null ? attributes : RequestAttributes.empty();
        List<String> codes = carried.values(policy.attributeName());
        if (codes == null || codes.size() != 1) {
            throw required("이 Universe 는 조회 목적을 고른 뒤에 질문할 수 있습니다.");
        }
        InquiryPurposeOption option = policy.option(codes.get(0));
        if (option == null) {
            throw required("목록에 없는 조회 목적입니다. 조회 목적을 다시 골라 주세요.");
        }
        List<String> reasons = carried.values(policy.reasonAttributeName());
        return new Carried(option, keptReason(option, reasons == null || reasons.isEmpty() ? null : reasons.get(0)));
    }

    private void saveInquiry(Admitted admitted, String userId, InquiryPurposeInquiryKind kind, String workflowId,
                             Integer resultIndex, String fileFormat) {
        AuditOrigin origin = AuditOrigin.current();
        Long choiceId = admitted.choiceId();
        inquiryRepository.save(InquiryPurposeInquiry.builder()
                .universeId(admitted.universeId())
                .userId(userId)
                .kind(kind)
                .workflowId(workflowId)
                .resultIndex(resultIndex)
                .fileFormat(fileFormat)
                .choiceId(choiceId == InquiryPurposeGate.UNDECLARED ? null : choiceId)
                .occurredAt(LocalDateTime.now())
                .channel(origin.channel())
                .clientIp(origin.clientIp())
                .build());
    }

    @Transactional(readOnly = true)
    public Page<InquiryPurposeChoiceDto> search(Long universeId, LocalDate from, LocalDate to, String userId,
                                                String code, int page, int size) {
        return withTurnCounts(choiceRepository.search(universeId, start(from), end(to), blankToNull(userId),
                blankToNull(code), PageBounds.of(Math.max(page, 0), Math.min(Math.max(size, 1), PAGE_MAX))));
    }

    /** 기간의 고른 기록 전부, 최근 것부터 — {@link #EXPORT_MAX_CHOICES} 건을 넘으면 거절이다. */
    @Transactional(readOnly = true)
    public List<InquiryPurposeChoiceDto> exportChoices(Long universeId, LocalDate from, LocalDate to, String userId,
                                                       String code) {
        // search 를 쓰지 않는다 — 그 쪽 상한(PAGE_MAX)에 잘리면 파일이 말없이 최근 기록만 담는다.
        Page<InquiryPurposeChoice> rows = choiceRepository.search(universeId, start(from), end(to),
                blankToNull(userId), blankToNull(code), PageRequest.of(0, EXPORT_MAX_CHOICES));
        if (rows.getTotalElements() > EXPORT_MAX_CHOICES) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "한 번에 " + EXPORT_MAX_CHOICES + "건까지 내보낼 수 있습니다. 기간을 좁혀 나눠 받아 주세요.");
        }
        return withTurnCounts(rows).getContent();
    }

    private Page<InquiryPurposeChoiceDto> withTurnCounts(Page<InquiryPurposeChoice> rows) {
        Map<Long, Object[]> counts = new HashMap<>();
        for (Object[] row : InListChunks.query(rows.getContent().stream().map(InquiryPurposeChoice::getId).toList(),
                workflowRepository::countByInquiryPurposeChoice)) {
            counts.put((Long) row[0], row);
        }
        return rows.map(c -> {
            Object[] count = counts.get(c.getId());
            return InquiryPurposeChoiceDto.of(c, count == null ? 0L : ((Number) count[1]).longValue(),
                    count == null ? null : (LocalDateTime) count[2]);
        });
    }

    /** 고른 기록들 아래에서 물은 최상위 turn — 다른 Universe 의 기록은 건너뛴다. */
    @Transactional(readOnly = true)
    public List<InquiryPurposeQuestionDto> questions(Long universeId, List<Long> choiceIds) {
        Set<Long> visible = visibleChoices(universeId, choiceIds);
        if (visible.isEmpty()) {
            return List.of();
        }
        // 시각 순서는 청크 안에서만 선다 — 한 기록의 turn 은 한 청크에 다 있으니 기록별로 묶어 읽는 쪽은 순서를 잃지 않는다.
        List<Workflow> turns = InListChunks.query(visible,
                workflowRepository::findByInquiryPurposeChoiceIdInAndParentWorkflowIdIsNullOrderByWorkflowStartAsc);
        Map<String, String> texts = turns.isEmpty() ? Map.of() : textStoreService.readBatch(TextStoreEntityType.WORKFLOW,
                turns.stream().map(Workflow::getWorkflowId).toList(), WorkflowService.INPUT_QUESTION_FIELD);
        List<InquiryPurposeQuestionDto> out = new ArrayList<>(turns.size());
        for (Workflow w : turns) {
            out.add(new InquiryPurposeQuestionDto(w.getInquiryPurposeChoiceId(), w.getWorkflowId(),
                    w.getWorkflowStart(), w.getWorkflowStatus() == null ? null : w.getWorkflowStatus().name(),
                    preview(texts.get(w.getWorkflowId()))));
        }
        return out;
    }

    /** 고른 기록들 아래의 질문이 아닌 조회 — 다른 Universe 의 기록은 건너뛴다. */
    @Transactional(readOnly = true)
    public List<InquiryPurposeInquiryDto> inquiries(Long universeId, List<Long> choiceIds) {
        Set<Long> visible = visibleChoices(universeId, choiceIds);
        if (visible.isEmpty()) {
            return List.of();
        }
        return InListChunks.query(visible, inquiryRepository::findByChoiceIdInOrderByOccurredAtAscIdAsc).stream()
                .map(i -> new InquiryPurposeInquiryDto(i.getChoiceId(), i.getKind().name(), i.getWorkflowId(),
                        i.getFileFormat(), i.getOccurredAt()))
                .toList();
    }

    private Set<Long> visibleChoices(Long universeId, List<Long> choiceIds) {
        Set<Long> visible = new HashSet<>();
        if (choiceIds == null || choiceIds.isEmpty()) {
            return visible;
        }
        InListChunks.query(choiceIds, choiceRepository::findAllById).stream()
                .filter(c -> c.getUniverseId().equals(universeId))
                .forEach(c -> visible.add(c.getId()));
        return visible;
    }

    /** 그 사람이 선언 없이 받은 조회, 최근 것부터 — 질문 turn 과 질문이 아닌 조회를 한 줄로 섞는다. */
    @Transactional(readOnly = true)
    public Page<InquiryPurposeUndeclaredDto> undeclaredOf(String userId, int page, int size) {
        Long universeId = settingService.universeIdOf(userId);
        return mergedUndeclared(p -> workflowRepository.findUndeclaredTurnsOf(universeId, userId, p),
                p -> inquiryRepository.findUndeclaredOf(universeId, userId, p), page, size, false);
    }

    /** 기간의 선언 없는 조회 — 기록을 읽는 사람이 Universe 안에서 본다. 사람을 비우면 거르지 않는다. */
    @Transactional(readOnly = true)
    public Page<InquiryPurposeUndeclaredDto> undeclaredRecord(Long universeId, LocalDate from, LocalDate to,
                                                              String userId, int page, int size) {
        LocalDateTime start = start(from);
        LocalDateTime end = end(to);
        String person = blankToNull(userId);
        return mergedUndeclared(p -> workflowRepository.findUndeclaredTurnsBetween(universeId, start, end, person, p),
                p -> inquiryRepository.findUndeclaredBetween(universeId, start, end, person, p), page, size, true);
    }

    private record UndeclaredEntry(LocalDateTime at, String key, Workflow turn, InquiryPurposeInquiry inquiry) {}

    // 두 표를 시각 순으로 섞은 한 쪽을 읽으려면 각 표의 앞쪽 (page+1)*size 줄이 있으면 된다 — 뒤 쪽일수록 읽는 폭이 는다.
    private Page<InquiryPurposeUndeclaredDto> mergedUndeclared(
            Function<PageRequest, Page<Workflow>> turns, Function<PageRequest, Page<InquiryPurposeInquiry>> inquiries,
            int page, int size, boolean withUser) {
        int pageNo = Math.max(page, 0);
        int pageSize = Math.min(Math.max(size, 1), PAGE_MAX);
        long window = ((long) pageNo + 1) * pageSize;
        if (window > MAX_UNDECLARED_WINDOW) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이 뒤 쪽은 읽을 수 없습니다. 기간이나 사용자로 좁혀 주세요.");
        }
        Page<Workflow> turnPage = turns.apply(PageRequest.of(0, (int) window));
        Page<InquiryPurposeInquiry> inquiryPage = inquiries.apply(PageRequest.of(0, (int) window));
        List<UndeclaredEntry> all = new ArrayList<>();
        turnPage.getContent().forEach(w -> all.add(new UndeclaredEntry(w.getWorkflowStart(),
                KEY_QUESTION + w.getWorkflowId(), w, null)));
        inquiryPage.getContent().forEach(i -> all.add(new UndeclaredEntry(i.getOccurredAt(),
                KEY_INQUIRY + i.getId(), null, i)));
        all.sort(Comparator.comparing(UndeclaredEntry::at, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(UndeclaredEntry::key, Comparator.reverseOrder()));
        List<UndeclaredEntry> slice = all.subList(Math.min((int) ((long) pageNo * pageSize), all.size()),
                Math.min((int) window, all.size()));
        List<String> turnIds = slice.stream().filter(e -> e.turn() != null).map(e -> e.turn().getWorkflowId()).toList();
        Map<String, String> texts = turnIds.isEmpty() ? Map.of() : textStoreService.readBatch(TextStoreEntityType.WORKFLOW,
                turnIds, WorkflowService.INPUT_QUESTION_FIELD);
        List<InquiryPurposeUndeclaredDto> out = new ArrayList<>(slice.size());
        for (UndeclaredEntry e : slice) {
            if (e.turn() != null) {
                Workflow w = e.turn();
                out.add(new InquiryPurposeUndeclaredDto(e.key(), KIND_QUESTION, w.getWorkflowId(), e.at(),
                        preview(texts.get(w.getWorkflowId())), null, withUser ? w.getUserId() : null));
            } else {
                InquiryPurposeInquiry i = e.inquiry();
                out.add(new InquiryPurposeUndeclaredDto(e.key(), i.getKind().name(), i.getWorkflowId(), e.at(), null,
                        i.getFileFormat(), withUser ? i.getUserId() : null));
            }
        }
        return new PageImpl<>(out, PageRequest.of(pageNo, pageSize),
                turnPage.getTotalElements() + inquiryPage.getTotalElements());
    }

    /**
     * 나중에 선언한다 — 그 사람이 선언 없이 받은 조회 여럿에 목적 하나를 달아 줄 하나를 더하고, 그 줄을 가리키게 한다. 하나라도 그 사람의
     * 것이 아니거나 이 Universe 의 것이 아니거나 이미 선언됐으면 아무것도 쓰지 않고 거절한다.
     */
    @Transactional
    public InquiryPurposeChoiceDto declare(String userId, String code, String reason, List<String> keys) {
        Declaration d = declaration(userId, code, reason, keys);
        InquiryPurposeChoice saved = choiceRepository.save(newChoice(d.universeId(), userId, d.option(), d.reason()));
        int declaredTurns = d.turnIds().isEmpty() ? 0
                : workflowRepository.declareInquiryPurpose(d.turnIds(), saved.getId());
        int declaredRows = d.inquiryIds().isEmpty() ? 0 : inquiryRepository.declare(d.inquiryIds(), saved.getId());
        // 읽은 뒤 쓰기 전에 다른 선언이 먼저 들어간 것 — 일부만 달린 채 두지 않는다.
        if (declaredTurns + declaredRows != d.count()) {
            throw cannotDeclare();
        }
        return InquiryPurposeChoiceDto.of(saved, (long) declaredTurns, null).withAttributes(d.policy())
                .withDeclared(declaredTurns + declaredRows);
    }

    /**
     * {@link #declare} 가 지금 거절할 선언이면 같은 거절로 던지고, 아니면 고른 목적을 돌려준다 — 아무것도 쓰지 않는다. 선언 전에 사람에게
     * 물을 때, 답해도 쓰이지 않을 물음을 내지 않으려고 쓴다.
     */
    @Transactional(readOnly = true)
    public InquiryPurposeOption checkDeclaration(String userId, String code, String reason, List<String> keys) {
        return declaration(userId, code, reason, keys).option();
    }

    private record Declaration(Long universeId, InquiryPurposePolicy policy, InquiryPurposeOption option,
                               String reason, int count, List<String> turnIds, List<Long> inquiryIds) {}

    // 하나라도 그 사람의 것이 아니거나 이 Universe 의 것이 아니거나 이미 선언됐으면 거절한다.
    private Declaration declaration(String userId, String code, String reason, List<String> keys) {
        Long universeId = settingService.universeIdOf(userId);
        InquiryPurposePolicy policy = policyOf(universeId);
        if (!policy.enabled()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이 Universe 는 조회 목적을 받지 않습니다.");
        }
        InquiryPurposeOption option = policy.option(code);
        if (option == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "목록에 없는 조회 목적입니다.");
        }
        String kept = keptReason(option, reason);
        Set<String> distinct = keys == null ? Set.of() : new LinkedHashSet<>(keys);
        if (distinct.isEmpty() || distinct.size() > MAX_DECLARED_KEYS) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "선언할 조회를 1~" + MAX_DECLARED_KEYS + "건 골라 주세요.");
        }
        List<String> turnIds = new ArrayList<>();
        List<Long> inquiryIds = new ArrayList<>();
        for (String key : distinct) {
            if (key != null && key.startsWith(KEY_QUESTION) && key.length() > KEY_QUESTION.length()) {
                turnIds.add(key.substring(KEY_QUESTION.length()));
            } else if (key != null && key.startsWith(KEY_INQUIRY)) {
                inquiryIds.add(inquiryId(key));
            } else {
                throw cannotDeclare();
            }
        }
        List<Workflow> turns = turnIds.isEmpty() ? List.of() : workflowRepository.findAllById(turnIds);
        List<InquiryPurposeInquiry> rows = inquiryIds.isEmpty() ? List.of() : inquiryRepository.findAllById(inquiryIds);
        boolean mine = turns.size() == turnIds.size() && rows.size() == inquiryIds.size()
                && turns.stream().allMatch(w -> userId.equals(w.getUserId()) && universeId.equals(w.getUniverseId())
                        && w.isInquiryPurposeUndeclared() && w.getParentWorkflowId() == null
                        && w.getInquiryPurposeChoiceId() == null)
                && rows.stream().allMatch(i -> userId.equals(i.getUserId()) && universeId.equals(i.getUniverseId())
                        && i.getChoiceId() == null);
        if (!mine) {
            throw cannotDeclare();
        }
        return new Declaration(universeId, policy, option, kept, distinct.size(), turnIds, inquiryIds);
    }

    private static Long inquiryId(String key) {
        try {
            return Long.valueOf(key.substring(KEY_INQUIRY.length()));
        } catch (NumberFormatException e) {
            throw cannotDeclare();
        }
    }

    private static BusinessException cannotDeclare() {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "선언할 수 없는 조회가 있습니다. 본인이 선언 없이 받은 이 Universe 의 조회만 선언할 수 있습니다.");
    }

    private static String preview(String text) {
        return text != null && text.length() > QUESTION_PREVIEW ? text.substring(0, QUESTION_PREVIEW) : text;
    }

    private InquiryPurposeChoice newChoice(Long universeId, String userId, InquiryPurposeOption option, String reason) {
        AuditOrigin origin = AuditOrigin.current();
        return InquiryPurposeChoice.builder()
                .universeId(universeId)
                .userId(userId)
                .purposeCode(option.code())
                .purposeName(option.name())
                .reason(reason)
                .channel(origin.channel())
                .clientIp(origin.clientIp())
                .chosenAt(LocalDateTime.now())
                .build();
    }

    private static String keptReason(InquiryPurposeOption option, String reason) {
        String trimmed = blankToNull(reason == null ? null : reason.strip());
        return switch (option.reasonOrDefault()) {
            case NONE -> null;
            case REQUIRED -> {
                if (trimmed == null) {
                    throw required("'" + option.name() + "' 목적은 이용 사유를 적어야 합니다.");
                }
                yield limited(trimmed);
            }
            case OPTIONAL -> trimmed == null ? null : limited(trimmed);
        };
    }

    private static String limited(String reason) {
        if (reason.length() > MAX_REASON_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이용 사유는 " + MAX_REASON_LENGTH + "자까지 적을 수 있습니다.");
        }
        return reason;
    }

    private static BusinessException required(String message) {
        return new BusinessException(ExceptionMessage.INQUIRY_PURPOSE_REQUIRED, message);
    }

    /** 저장이 받는 모양으로 고르고 쓰지는 않는다 — 저장 전에 거절할 것을 미리 재는 쪽(확인 카드)도 이것으로 같은 판정을 한다. */
    public static InquiryPurposePolicy validate(InquiryPurposePolicy incoming) {
        if (incoming == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "조회 목적 설정이 비었습니다.");
        }
        String attribute = blankToNull(incoming.attributeName() == null ? null : incoming.attributeName().strip());
        if (attribute == null) {
            attribute = InquiryPurposePolicy.DEFAULT_ATTRIBUTE;
        }
        if (attribute.length() > 90 || !ATTRIBUTE.matcher(attribute).matches()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Request Attribute 이름은 글자·숫자·_ . : - 로 90자까지 적습니다.");
        }
        List<InquiryPurposeOption> options = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        for (InquiryPurposeOption o : incoming.options() == null ? List.<InquiryPurposeOption>of() : incoming.options()) {
            String code = o.code() == null ? "" : o.code().strip();
            String name = o.name() == null ? "" : o.name().strip();
            if (!CODE.matcher(code).matches()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "목적 코드는 영문·숫자·_·- 로 50자까지 적습니다: " + code);
            }
            if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "목적 이름은 1~" + MAX_NAME_LENGTH + "자입니다: " + code);
            }
            if (!codes.add(code)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "같은 목적 코드가 두 번 있습니다: " + code);
            }
            options.add(new InquiryPurposeOption(code, name, o.reasonOrDefault()));
        }
        if (options.size() > MAX_OPTIONS) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "목적은 " + MAX_OPTIONS + "개까지 둘 수 있습니다.");
        }
        if (incoming.enabled() && options.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "조회 목적을 켜려면 목적을 하나 이상 두어야 합니다.");
        }
        optionsJson(options);
        return new InquiryPurposePolicy(incoming.enabled(), incoming.allowChange(), attribute, List.copyOf(options),
                incoming.timing(), incoming.countOutputs());
    }

    private static String optionsJson(List<InquiryPurposeOption> options) {
        String json;
        try {
            json = MAPPER.writeValueAsString(options);
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "목적 목록을 저장할 수 없습니다.");
        }
        if (Utf8Text.exceedsBytes(json, MAX_OPTIONS_JSON_BYTES)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "목적 목록이 너무 깁니다. 목적 수나 이름을 줄여 주세요.");
        }
        return json;
    }

    private static InquiryPurposePolicy read(UniverseConfig row) {
        List<InquiryPurposeOption> options = List.of();
        if (row.getInquiryPurposeOptions() != null) {
            try {
                options = List.copyOf(MAPPER.readValue(row.getInquiryPurposeOptions(),
                        new TypeReference<List<InquiryPurposeOption>>() {}));
            } catch (Exception e) {
                // 읽지 못한 목록은 빈 목록이다 — 켜진 Universe 면 아무도 고를 수 없어 질문이 닫힌다(열리는 쪽으로 틀리지 않는다).
                log.warn("조회 목적 목록을 읽지 못했다 (universeId={}): {}", row.getUniverseId(), e.getClass().getSimpleName());
            }
        }
        String attribute = row.getInquiryPurposeAttribute() != null
                ? row.getInquiryPurposeAttribute() : InquiryPurposePolicy.DEFAULT_ATTRIBUTE;
        return new InquiryPurposePolicy(Boolean.TRUE.equals(row.getInquiryPurposeEnabled()),
                !Boolean.FALSE.equals(row.getInquiryPurposeAllowChange()), attribute, options,
                InquiryPurposeTiming.of(row.getInquiryPurposeTiming()),
                Boolean.TRUE.equals(row.getInquiryPurposeCountOutputs()));
    }

    private static LocalDateTime start(LocalDate from) {
        return (from != null ? from : LocalDate.now().minusDays(30)).atStartOfDay();
    }

    private static LocalDateTime end(LocalDate to) {
        return (to != null ? to : LocalDate.now()).plusDays(1).atStartOfDay();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
