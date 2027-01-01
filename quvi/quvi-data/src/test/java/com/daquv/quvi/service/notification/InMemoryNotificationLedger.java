package com.daquv.quvi.service.notification;

import com.daquv.quvi.entity.NotificationDailySentId;
import com.daquv.quvi.entity.NotificationHeldCount;
import com.daquv.quvi.entity.NotificationHeldCountId;
import com.daquv.quvi.entity.NotificationSentMarkId;
import com.daquv.quvi.repository.NotificationDailySentRepository;
import com.daquv.quvi.repository.NotificationHeldCountRepository;
import com.daquv.quvi.repository.NotificationSentMarkRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.NamedLock;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/** 장부의 표를 map 으로 둔 {@link NotificationLedger} — Spring 없이 도는 테스트가 쓴다. 표의 JPQL 은 {@code NotificationLedgerTablesTest} 가 본다. */
public final class InMemoryNotificationLedger {

    private InMemoryNotificationLedger() {
    }

    public static NotificationLedger create(TextStoreService textStore, NamedLock lock) {
        return new NotificationLedger(textStore, lock, new DailySent(), new SentMarks(), new HeldCounts());
    }

    private static final class DailySent implements NotificationDailySentRepository {
        private final Map<NotificationDailySentId, Integer> rows = new LinkedHashMap<>();

        @Override
        public int claim(Long universeId, String recipientId, LocalDate day, int limit) {
            NotificationDailySentId id = new NotificationDailySentId(universeId, recipientId, day);
            Integer n = rows.get(id);
            if (n == null || n >= limit) return 0;
            rows.put(id, n + 1);
            return 1;
        }

        @Override
        public int add(Long universeId, String recipientId, LocalDate day, int n) {
            NotificationDailySentId id = new NotificationDailySentId(universeId, recipientId, day);
            Integer count = rows.get(id);
            if (count == null) return 0;
            rows.put(id, count + n);
            return 1;
        }

        @Override
        public int insert(Long universeId, String recipientId, LocalDate day, int n) {
            if (rows.putIfAbsent(new NotificationDailySentId(universeId, recipientId, day), n) != null) {
                throw new IllegalStateException("duplicate key");
            }
            return 1;
        }

        @Override
        public boolean existsByUniverseIdAndRecipientIdAndSentDay(Long universeId, String recipientId, LocalDate sentDay) {
            return rows.containsKey(new NotificationDailySentId(universeId, recipientId, sentDay));
        }

        @Override
        public int release(Long universeId, String recipientId, LocalDate day) {
            NotificationDailySentId id = new NotificationDailySentId(universeId, recipientId, day);
            Integer n = rows.get(id);
            if (n == null || n <= 0) return 0;
            rows.put(id, n - 1);
            return 1;
        }

        @Override
        public int deleteBefore(Long universeId, LocalDate day) {
            return removeIf(rows, id -> id.getUniverseId().equals(universeId) && id.getSentDay().isBefore(day));
        }

        @Override
        public int deleteByUniverseId(Long universeId) {
            return removeIf(rows, id -> id.getUniverseId().equals(universeId));
        }
    }

    private static final class SentMarks implements NotificationSentMarkRepository {
        private final Map<NotificationSentMarkId, LocalDateTime> rows = new LinkedHashMap<>();

        @Override
        public Optional<LocalDateTime> findSentAt(Long universeId, String recipientId, String fingerprint) {
            return Optional.ofNullable(rows.get(new NotificationSentMarkId(universeId, recipientId, fingerprint)));
        }

        @Override
        public int insert(Long universeId, String recipientId, String fingerprint, LocalDateTime sentAt) {
            if (rows.putIfAbsent(new NotificationSentMarkId(universeId, recipientId, fingerprint), sentAt) != null) {
                throw new IllegalStateException("duplicate key");
            }
            return 1;
        }

        @Override
        public int deleteSentUpTo(Long universeId, LocalDateTime cutoff) {
            return removeIf(rows, id -> id.getUniverseId().equals(universeId) && !rows.get(id).isAfter(cutoff));
        }

        @Override
        public int deleteIfSentBy(Long universeId, String recipientId, String fingerprint, LocalDateTime sentAt) {
            NotificationSentMarkId key = new NotificationSentMarkId(universeId, recipientId, fingerprint);
            LocalDateTime at = rows.get(key);
            if (at == null || at.isAfter(sentAt)) return 0;
            rows.remove(key);
            return 1;
        }

        @Override
        public int deleteByUniverseId(Long universeId) {
            return removeIf(rows, id -> id.getUniverseId().equals(universeId));
        }
    }

    private static final class HeldCounts implements NotificationHeldCountRepository {
        private final Map<NotificationHeldCountId, Integer> rows = new LinkedHashMap<>();

        @Override
        public int add(Long universeId, String recipientId, String reason, int n) {
            NotificationHeldCountId id = new NotificationHeldCountId(universeId, recipientId, reason);
            if (!rows.containsKey(id)) return 0;
            rows.merge(id, n, Integer::sum);
            return 1;
        }

        @Override
        public int insert(Long universeId, String recipientId, String reason, int n) {
            if (rows.putIfAbsent(new NotificationHeldCountId(universeId, recipientId, reason), n) != null) {
                throw new IllegalStateException("duplicate key");
            }
            return 1;
        }

        @Override
        public List<NotificationHeldCount> findByUniverseIdAndRecipientId(Long universeId, String recipientId) {
            List<NotificationHeldCount> out = new ArrayList<>();
            rows.forEach((id, n) -> {
                if (id.getUniverseId().equals(universeId) && Objects.equals(id.getRecipientId(), recipientId)) {
                    out.add(new NotificationHeldCount(universeId, recipientId, id.getReason(), n));
                }
            });
            return out;
        }

        @Override
        public int deleteByRecipient(Long universeId, String recipientId) {
            return removeIf(rows, id -> id.getUniverseId().equals(universeId)
                    && Objects.equals(id.getRecipientId(), recipientId));
        }

        @Override
        public int deleteByUniverseId(Long universeId) {
            return removeIf(rows, id -> id.getUniverseId().equals(universeId));
        }
    }

    private static <K> int removeIf(Map<K, ?> rows, Predicate<K> match) {
        List<K> gone = rows.keySet().stream().filter(match).toList();
        gone.forEach(rows::remove);
        return gone.size();
    }
}
