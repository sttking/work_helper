package com.daquv.quviagent.apps;

import java.math.BigInteger;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.contract.AppsApi.AppFolder;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.store.LongTexts;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 사람이 앱에 남기는 자국 — 핀과 그 순서, 마지막으로 연 때, 목록에서 숨김, 폴더. 모두 그 사람의 것이고 앱의 위치·공개 범위·권한을 바꾸지 않으며, 앱이 열 수 없게
 * 돼도 지우지 않는다. 지우는 것은 사람이 떼는 것과 계정 삭제뿐이다.
 *
 * <p>불변식: 사람 한 명은 앱 하나에 줄 하나만 둔다 — 기본 키 {@code (user_id, app_id)} 가 동시에 남기는 두 요청의 승자를 정한다.
 * 폴더는 사람마다 글 하나이고 쓸 때마다 통째로 바뀐다.
 */
@Service
class AppMarks implements AccountDeletions {

    private static final String FOLDERS_TYPE = "app_folders";
    private static final String FOLDERS_FIELD = "folders";
    private static final Pattern LEGACY_SUFFIX = Pattern.compile("[0-9]+");
    private static final TypeReference<List<AppFolder>> FOLDER_LIST = new TypeReference<>() { };

    private final QuringAppMarkRepository marks;
    private final LongTexts texts;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    AppMarks(QuringAppMarkRepository marks, LongTexts texts, ObjectMapper json,
             PlatformTransactionManager transactionManager) {
        this.marks = marks;
        this.texts = texts;
        this.json = json;
        this.tx = new TransactionTemplate(transactionManager);
    }

    List<QuringAppMark> of(PersonKey person) {
        return tx.execute(status -> marks.findByUserId(person.userId()));
    }

    List<AppFolder> foldersOf(PersonKey person) {
        return tx.execute(status -> {
            String text = texts.read(FOLDERS_TYPE, person.userId(), FOLDERS_FIELD);
            if (text == null) {
                text = legacyFolders(person.userId());
            }
            if (text == null) {
                return List.<AppFolder>of();
            }
            try {
                return json.readValue(text, FOLDER_LIST);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("the folders of '" + person.userId() + "' are unreadable", e);
            }
        });
    }

    /**
     * 앱이 지금 보이는지는 꽂을 때 묻지 않는다 — 별표와 같은 까닭이다. 이미 꽂힌 앱을 다시 꽂아도 같은 끝이다.
     *
     * @return 그 앱을 마지막으로 연 때 — 연 적이 없으면 null
     */
    LocalDateTime pin(PersonKey person, String appId) {
        LocalDateTime now = now();
        for (int attempt = 0; attempt < 2; attempt++) {
            Optional<QuringAppMark> row = tx.execute(status -> marks.findOne(person.userId(), appId));
            if (row.isPresent()) {
                if (!row.get().isPinned()) {
                    tx.executeWithoutResult(status -> marks.pin(person.userId(), appId, now));
                }
                return row.get().getLastOpenedAt();
            }
            if (inserted(QuringAppMark.builder().userId(person.userId()).appId(appId).pinned(true).pinnedAt(now)
                    .build())) {
                return null;
            }
        }
        throw new IllegalStateException("the pin of '" + person.userId() + "' kept changing");
    }

    /** 핀을 뗀다 — 꽂지 않은 앱을 떼는 것도 같은 끝이다. 연 때가 남아 있으면 그 줄은 남는다. */
    void unpin(PersonKey person, String appId) {
        tx.executeWithoutResult(status -> {
            marks.unpin(person.userId(), appId);
            marks.deleteEmpty(person.userId(), appId);
        });
    }

    /** 핀을 선 순서로 — 순서를 정하지 않은 핀은 뒤에 앱 id 순으로 온다. */
    List<String> pinned(PersonKey person) {
        return of(person).stream().filter(QuringAppMark::isPinned)
                .sorted(Comparator.comparing(QuringAppMark::getPinOrder, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(QuringAppMark::getAppId))
                .map(QuringAppMark::getAppId).toList();
    }

    /**
     * 핀의 순서를 바꾼다. 부른 쪽에 보이지 않은 핀(지금 열 수 없는 앱, 첫 화면으로 따로 선 앱)은 {@code wanted} 에 없으므로 제자리에 두고,
     * 부른 핀들만 그 핀들이 서 있던 자리에 새 순서로 세운다. 꽂지 않은 앱은 무시한다.
     *
     * @return 바뀐 뒤 핀 전부의 순서
     */
    List<String> orderPins(PersonKey person, List<String> wanted) {
        List<String> now = pinned(person);
        Set<String> moving = new HashSet<>(wanted);
        moving.retainAll(new HashSet<>(now));
        Iterator<String> next = wanted.stream().filter(moving::contains).iterator();
        List<String> after = now.stream().map(id -> moving.contains(id) ? next.next() : id).toList();
        tx.executeWithoutResult(status -> {
            for (int place = 0; place < after.size(); place++) {
                marks.order(person.userId(), after.get(place), place);
            }
        });
        return after;
    }

    /** 연 때를 지금으로 한다. 열린 것을 막지 않으므로 졌을 때도 조용하다. */
    void opened(PersonKey person, String appId) {
        LocalDateTime now = now();
        for (int attempt = 0; attempt < 2; attempt++) {
            if (tx.execute(status -> marks.opened(person.userId(), appId, now)) > 0) {
                return;
            }
            if (inserted(QuringAppMark.builder().userId(person.userId()).appId(appId).pinned(false).lastOpenedAt(now)
                    .build())) {
                return;
            }
        }
        // 두 번 졌다면 함께 연 다른 요청이 그 줄을 방금 쓴 것이라 연 때는 이미 지금에 가깝다.
    }

    /** 이 사람의 목록에서만 숨긴다 — 앱이 바뀌어도 본인이 다시 보이게 할 때까지 남는다. */
    void hide(PersonKey person, String appId) {
        LocalDateTime now = now();
        for (int attempt = 0; attempt < 2; attempt++) {
            if (tx.execute(status -> marks.hide(person.userId(), appId, now)) > 0) {
                return;
            }
            if (inserted(QuringAppMark.builder().userId(person.userId()).appId(appId).pinned(false).hiddenAt(now)
                    .build())) {
                return;
            }
        }
        throw new IllegalStateException("the mark of '" + person.userId() + "' kept changing");
    }

    /** 다시 보이게 한다 — 숨기지 않은 앱이어도 같은 끝이다. */
    void unhide(PersonKey person, String appId) {
        tx.executeWithoutResult(status -> {
            marks.unhide(person.userId(), appId);
            marks.deleteEmpty(person.userId(), appId);
        });
    }

    /** 폴더 한 벌을 통째로 바꾼다. @param folders {@link AppFolderRules#check} 를 지난 것 */
    void replaceFolders(PersonKey person, List<AppFolder> folders) {
        String text;
        try {
            text = json.writeValueAsString(folders);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("folders cannot be written", e);
        }
        // 같은 칸을 두 요청이 함께 쓰면 하나가 키 위반으로 진다 — 다시 쓰면 나중 것이 이긴 것으로 끝난다.
        for (int attempt = 0; ; attempt++) {
            try {
                tx.executeWithoutResult(status -> {
                    texts.write(FOLDERS_TYPE, person.userId(), FOLDERS_FIELD, text);
                    legacySlots(person.userId()).forEach(slot -> texts.delete(FOLDERS_TYPE, slot));
                });
                return;
            } catch (DataIntegrityViolationException lost) {
                if (attempt >= 1) {
                    throw lost;
                }
            }
        }
    }

    @Override
    public void accountDeleted(String userId) {
        tx.executeWithoutResult(status -> {
            marks.deleteByUser(userId);
            texts.delete(FOLDERS_TYPE, userId);
            legacySlots(userId).forEach(slot -> texts.delete(FOLDERS_TYPE, slot));
        });
    }

    // 폴더가 사람×Universe 마다 칸 하나({@code 사람:숫자})였던 때의 것 — 사람의 칸이 아직 없으면 가장 작은 Universe 의 것을 읽고,
    // 사람이 폴더를 쓰면 그 칸으로 옮겨 가며 옛 칸은 지워진다.
    private String legacyFolders(String userId) {
        String prefix = userId + ":";
        return legacySlots(userId).stream()
                .min(Comparator.comparing(slot -> new BigInteger(slot.substring(prefix.length()))))
                .map(slot -> texts.read(FOLDERS_TYPE, slot, FOLDERS_FIELD)).orElse(null);
    }

    // 이름이 다른 사람의 것 앞부분일 수 있다("a" 와 "a:1") — 뒤가 숫자 하나뿐인 칸만 이 사람의 것이다.
    private List<String> legacySlots(String userId) {
        String prefix = userId + ":";
        return texts.entityIds(FOLDERS_TYPE, prefix).stream()
                .filter(slot -> LEGACY_SUFFIX.matcher(slot.substring(prefix.length())).matches()).toList();
    }

    private boolean inserted(QuringAppMark mark) {
        try {
            tx.executeWithoutResult(status -> marks.saveAndFlush(mark));
            return true;
        } catch (DataIntegrityViolationException lost) {
            return false;
        }
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(Clock.systemUTC());
    }
}
