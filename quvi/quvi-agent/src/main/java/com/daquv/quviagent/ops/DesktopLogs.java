package com.daquv.quviagent.ops;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.ops.log.LogRing;
import com.daquv.quviagent.ops.log.LogSecretMasker;
import com.daquv.quviagent.store.LongTexts;

/**
 * 한 사람의 데스크톱 앱에 관한 줄 — 앱이 올린 자기 로그와, 이 서버가 본 연결·끊김. 앱이 꺼졌거나 죽은 뒤에도, 서버가 다시 시작한 뒤에도
 * 읽혀야 해서 메모리가 아니라 긴 글 표에 둔다. 읽는 문은 그 사람의 id 하나만 받는다.
 *
 * <p>계약: 한 줄은 UTC 시각({@code 2026-01-01T00:00:00.000Z})으로 시작한다 — 읽을 때 그 순서로 세운다. 저장 전에 비밀값을 가린다.
 */
@Component
public class DesktopLogs implements AccountDeletions {

    static final String ENTITY = "desktopLog";

    private final LongTexts texts;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    DesktopLogs(LongTexts texts, PlatformTransactionManager transactions) {
        this(texts, new TransactionTemplate(transactions), Clock.systemUTC());
    }

    DesktopLogs(LongTexts texts, TransactionTemplate tx, Clock clock) {
        this.texts = texts;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * 앱이 올린 줄을 둔다. 같은 기기의 같은 첫 줄로 시작하는 묶음은 한 칸을 덮어쓴다 — 응답을 못 받고 다시 올려도 줄이 겹치지 않는다.
     */
    public int ingest(String userId, String device, List<String> lines) {
        List<String> kept = lines.stream().filter(line -> line != null && !line.isBlank())
                .map(line -> LogRing.capped(LogSecretMasker.mask(line.replace('\r', ' ').replace('\n', ' '))))
                .toList();
        if (kept.isEmpty()) {
            return 0;
        }
        String field = "app-" + digest(device + "\n" + kept.get(0));
        tx.executeWithoutResult(s -> texts.write(ENTITY, userId, field, String.join("\n", kept)));
        return kept.size();
    }

    /** 이 서버가 본 앱 연결의 일 — 연결, 끊김. */
    public void linkEvent(String userId, String device, String event) {
        String line = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS) + " INFO [" + device + "] server: " + event;
        tx.executeWithoutResult(s -> texts.write(ENTITY, userId, "link-" + UUID.randomUUID(),
                LogRing.capped(LogSecretMasker.mask(line))));
    }

    /** 그 사람의 줄 전부, 오래된 것부터. */
    public List<String> lines(String userId) {
        List<String> found = new ArrayList<>();
        for (String text : tx.execute(s -> texts.readFields(ENTITY, userId)).values()) {
            found.addAll(List.of(text.split("\n")));
        }
        found.sort(Comparator.comparing(DesktopLogs::timeOf));
        return found;
    }

    @Override
    public void accountDeleted(String userId) {
        texts.delete(ENTITY, userId);
    }

    private static String timeOf(String line) {
        int space = line.indexOf(' ');
        return space < 0 ? line : line.substring(0, space);
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8))).substring(0, 40);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
