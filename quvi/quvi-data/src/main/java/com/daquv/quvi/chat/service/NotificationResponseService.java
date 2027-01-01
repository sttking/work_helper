package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.dto.NotificationReportRequest;
import com.daquv.quvi.chat.dto.NotificationResponseView;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.QuFeedThreadService;
import com.daquv.quvi.service.issue.QuFeedIssueText;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationResponseLink;
import com.daquv.quvi.util.Hashes;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Notification 메일의 [응답하기] 링크로 들어온 사람이 그 Notification 의 근거 표를 보고 응답하는 자리. 응답은 신고다 — chat 의 신고와
 * 같은 등록({@link ChatVocService#createForNotification})으로 운영자에게 가고, 그 Notification 의 QuFeed Issue 에 댓글로도 남아
 * 운영자가 Issue 목록에서 본다.
 *
 * <p>신고자와 신고된 답의 주인이 다르다 — 답은 Notification 을 부른 사람의 turn 이고, 신고자는 링크를 연 사람이다. 그 예외를 여는 것은
 * 서명된 링크뿐이고, 여는 사람은 그 Notification 의 Universe 에 있어야 한다(VOC-A5).
 *
 * <p>근거 표 뒤의 행은 물은 사람이거나 둘 다 Access Rule 이 걸리지 않으면 그 turn 의 저장본, 아니면 여는 사람의 신원으로
 * 다시 읽은 행이다. 그 행을 고르면 남길 때 같은 길로 다시 읽어 화면에서 본 값과 같은지 대조한다.
 */
@Service
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class NotificationResponseService {

    private static final int MAX_DETAIL = 4000;

    private final NotificationResponseLink link;
    private final SettingService settingService;
    private final NotificationGate gate;
    private final Nl2sqlResultStorageService storage;
    private final ChatVocService chatVocService;
    private final QuFeedThreadService quFeedThreads;
    private final Nl2sqlRowsFileService rowsFileService;
    private final Nl2sqlResultRowsService rowsService;
    private final TransactionTemplate transaction;

    public NotificationResponseView view(String token) {
        NotificationResponseLink.Claims claims = open(token);
        Nl2sqlResultPageDto page = noticed(claims);
        boolean canDownload = rowsFileService.openableAsViewer(claims.workflowId(), claims.index());
        int from = rowsOf(page).size();
        // 근거 표 뒤를 처음부터 잇는다 — 한 번에 읽는 page 상한에서 끊기고, 그 뒤는 내려받기다.
        Nl2sqlResultRowsService.Continued after = canDownload && from < page.getRowCount()
                ? rowsService.continueAsViewer(claims.workflowId(), claims.index(), from, page.getRowCount())
                : null;
        List<Object[]> moreRows = after == null ? List.of() : after.rows();
        List<String> moreKeys = new ArrayList<>(moreRows.size());
        for (int i = 0; i < moreRows.size(); i++) {
            moreKeys.add(key(after, after.start() + i, moreRows.get(i)));
        }
        return new NotificationResponseView(claims.recipient(), kst(claims.sentAt()), kst(claims.expiresAt()), labels(page),
                rowsOf(page), page.getRowCount(), canDownload, moreRows, moreKeys,
                after != null && after.reread(), after != null && after.more(),
                after == null ? List.of() : after.accessNotices(),
                after == null || after.accessRules() == null ? List.of() : after.accessRules());
    }

    /** 그 Notification 의 근거 답의 행 전부 — Notification 에 실린 앞 행이 아니라 전부를, 여는 사람의 권한으로. */
    public Nl2sqlRowsFileService.RowsFile rows(String token, String format) {
        if (!Nl2sqlRowsFileService.CSV.equals(format) && !Nl2sqlRowsFileService.XLSX.equals(format)) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        NotificationResponseLink.Claims claims = open(token);
        return rowsFileService.fileAsViewer(claims.workflowId(), claims.index(), format);
    }

    /** 아무것도 남기지 않고 {@link #report} 가 링크·사유 때문에 거절할 것을 먼저 낸다. 고른 행은 신고할 때 읽어 다시 판정한다. */
    public void checkReport(NotificationReportRequest request) {
        open(request.token());
        String reason = request.reason() == null ? "" : request.reason().replaceAll("[\\r\\n]+", " ").strip();
        boolean noRows = (request.rows() == null || request.rows().isEmpty())
                && (request.moreRows() == null || request.moreRows().isEmpty());
        boolean noDetail = request.detail() == null || request.detail().isBlank();
        if (reason.isEmpty() || noRows && noDetail) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "사유를 고르고, 행을 고르거나 내용을 적어 주세요.");
        }
    }

    public ChatVocDto report(NotificationReportRequest request) {
        NotificationResponseLink.Claims claims = open(request.token());
        String reason = request.reason() == null ? "" : request.reason().replaceAll("[\\r\\n]+", " ").strip();
        String detail = request.detail() == null ? "" : request.detail().strip();
        if (detail.length() > MAX_DETAIL) {
            detail = detail.substring(0, MAX_DETAIL);
        }
        Nl2sqlResultPageDto page = noticed(claims);
        List<Object[]> picked = picked(claims, page, request.rows(), request.moreRows());
        if (reason.isEmpty() || picked.isEmpty() && detail.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "사유를 고르고, 행을 고르거나 내용을 적어 주세요.");
        }

        StringBuilder content = new StringBuilder("[사유] ").append(reason);
        if (!picked.isEmpty()) {
            content.append("\n\n").append(ChatVocService.PICKED_ROWS).append('\n').append(table(labels(page), picked));
        }
        if (!detail.isEmpty()) {
            content.append("\n\n").append(detail);
        }
        String sql = storage.readCanonicalSql(claims.workflowId(), claims.index());
        String utterance = "[Notification] 받는 곳 " + claims.recipient() + " · 보낸 시각 "
                + kst(claims.sentAt()) + " · Notification 을 부른 사람 " + claims.caller() + sentBy(claims)
                + (sql == null || sql.isBlank() ? "" : "\n\n[SQL Query]\n" + sql);

        // 신고 등록과 QuFeed Issue 댓글은 함께 남거나 함께 없다 — 댓글만 실패해 화면이 실패를 보이면 다시 누른 신고가 VOC 를 하나 더
        // 연다. 행을 다시 읽는 앞 단계는 원천을 기다릴 수 있어 이 트랜잭션 밖에 둔다.
        return transaction.execute(status -> {
            // QuFeed Issue 를 찾고 여는 잠금이 트랜잭션의 첫 조회여야 한다 — 신고 등록이 앞서면 잠금 뒤 판정이 앞선 스냅숏을 읽는다.
            quFeedThreads.lockNotificationResponses(claims.universeId());
            // 세션이 없다 — 답은 Notification 을 부른 사람의 turn 이고 신고자의 대화가 아니다.
            ChatVocDto voc = chatVocService.createForNotification(new ChatVocCreateRequest(AuthContext.getCurrentUserId(),
                    claims.universeId(), claims.workflowId(), null, utterance, content.toString()));
            respond(claims, page, "[신고]\n" + content, voc.id());
            return voc;
        });
    }

    // 응답은 그 배달이 있는 QuFeed Issue(받는 곳과 보낸 Trigger 마다 하나)의 댓글이다. 근거 표·SQL 은 그 Issue 가
    // 이 배달을 들지 않을 때만 댓글에 붙는다.
    private void respond(NotificationResponseLink.Claims claims, Nl2sqlResultPageDto page, String comment, Long vocId) {
        String body = QuFeedIssueText.body(claims.recipient(), claims.sentAt(), claims.caller(), null, null,
                labels(page), rowsOf(page), storage.readCanonicalSql(claims.workflowId(), claims.index()));
        quFeedThreads.respondToNotification(claims.universeId(), AuthContext.getCurrentUserId(),
                new QuFeedThreadService.QuFeedDelivery(claims.notificationKey(), claims.recipient(), claims.sentByTriggerId()),
                body, claims.workflowId(), comment, vocId);
    }

    // 링크가 Trigger 의 turn 이 보낸 알림이면 운영자가 VOC Issue 에서 그 Trigger 를 찾아가게 id 를 밝힌다.
    private String sentBy(NotificationResponseLink.Claims claims) {
        String triggerId = claims.reportedTriggerId();
        return triggerId == null ? "" : " · Notification 을 낸 Trigger " + triggerId;
    }

    // 링크가 맞고, 여는 사람이 그 Notification 의 Universe 에 있어야 한다. 다른 Universe 사람에게는 메일이 전달됐어도 열지 않는다.
    private NotificationResponseLink.Claims open(String token) {
        NotificationResponseLink.Claims claims = link.verify(token)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "링크가 맞지 않거나 기한이 지났습니다."));
        String userId = AuthContext.getCurrentUserId();
        if (userId == null || !Objects.equals(claims.universeId(), settingService.universeIdOf(userId))) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "이 Notification 의 Universe 사람만 응답할 수 있습니다.");
        }
        return claims;
    }

    private static String kst(long epochSecond) {
        return QuFeedIssueText.kst(epochSecond);
    }

    // 링크에 실린 행 수로 자른다 — 지금의 근거 표 최대 행으로 자르면 링크가 열린 7일 사이 운영자가 상한을 바꿨을 때 화면의
    // 근거 표·이어 보이는 시작점이 받은 메일과 어긋난다. 행 수가 없는 옛 링크만 지금 설정을 쓴다.
    private Nl2sqlResultPageDto noticed(NotificationResponseLink.Claims claims) {
        int rows = claims.rows() != null ? claims.rows() : gate.maxEvidenceRows(claims.universeId());
        return storage.noticedPage(claims.workflowId(), claims.index(), rows);
    }

    private static List<String> labels(Nl2sqlResultPageDto page) {
        List<String> out = new ArrayList<>();
        for (Nl2sqlSqlItem.Column c : page.getColumns() == null ? List.<Nl2sqlSqlItem.Column>of() : page.getColumns()) {
            out.add(c.label() == null || c.label().isBlank() ? c.name() : c.label());
        }
        return out;
    }

    private static List<Object[]> rowsOf(Nl2sqlResultPageDto page) {
        return page.getRows() == null ? List.of() : page.getRows();
    }

    private List<Object[]> picked(NotificationResponseLink.Claims claims, Nl2sqlResultPageDto page,
                                  List<Integer> indexes, List<String> moreKeys) {
        List<Object[]> out = picked(rowsOf(page), indexes);
        out.addAll(pickedMore(claims, rowsOf(page).size(), moreKeys));
        return out;
    }

    // 근거 표 뒤의 행은 다시 읽은 행일 수 있다 — 화면을 연 뒤 원천이 바뀌어 순서가 밀리면 같은 번호가 다른 행이다. 키는 읽은
    // 길(저장본 s·다시 읽음 r)·번호·그때 본 값의 digest 라, 남길 때 같은 길로 다시 읽어 셋이 다 맞을 때만 남긴다.
    private List<Object[]> pickedMore(NotificationResponseLink.Claims claims, int from, List<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        TreeMap<Integer, String> wanted = new TreeMap<>();
        for (String key : keys) {
            String[] parts = key == null ? new String[0] : key.split(":", 3);
            int offset;
            try {
                offset = Integer.parseInt(parts[1]);
            } catch (RuntimeException e) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT);
            }
            if (offset < 0) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT);
            }
            wanted.put(offset, key);
        }
        Nl2sqlResultRowsService.Continued rows = rowsService.continueAsViewer(claims.workflowId(), claims.index(), from,
                wanted.lastKey() + 1);
        List<Object[]> out = new ArrayList<>(wanted.size());
        for (Map.Entry<Integer, String> e : wanted.entrySet()) {
            int i = e.getKey() - rows.start();
            if (i < 0) {
                // 저장본 길에서 근거 표 안의 번호다 — 근거 표의 행은 rows 로 고른다.
                throw new BusinessException(ExceptionMessage.INVALID_INPUT);
            }
            if (i >= rows.rows().size() || !key(rows, e.getKey(), rows.rows().get(i)).equals(e.getValue())) {
                throw new BusinessException(HttpStatus.PRECONDITION_FAILED,
                        "표가 그 사이에 바뀌었습니다. 화면을 다시 열어 행을 골라 주세요.");
            }
            out.add(rows.rows().get(i));
        }
        return out;
    }

    private static String key(Nl2sqlResultRowsService.Continued rows, int offset, Object[] row) {
        return (rows.reread() ? "r" : "s") + ":" + offset + ":" + digest(row);
    }

    private static String digest(Object[] row) {
        return Hashes.sha256Hex(String.join("\u0001", cells(row)), 8);
    }

    private static List<Object[]> picked(List<Object[]> rows, List<Integer> indexes) {
        List<Object[]> out = new ArrayList<>();
        if (indexes == null) {
            return out;
        }
        for (Integer i : new TreeSet<>(indexes.stream().filter(Objects::nonNull).toList())) {
            if (i >= 0 && i < rows.size()) {
                out.add(rows.get(i));
            }
        }
        return out;
    }

    private static String table(List<String> columns, List<Object[]> rows) {
        return QuFeedIssueText.table(columns, rows);
    }

    private static List<String> cells(Object[] row) {
        List<String> cells = new ArrayList<>();
        for (Object v : row) {
            cells.add(v == null ? "" : v.toString());
        }
        return cells;
    }
}
