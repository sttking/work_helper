package com.daquv.quvi.service.atrest;

import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DeploymentSecretRepository;
import com.daquv.quvi.service.TextStoreService;

/**
 * 배포에 하나뿐이고 instance 여럿이 같은 값을 써야 하는 비밀 — {@code quvi_deployment_secret}. 동시에 처음 넣은 쪽 중 기본키가
 * 이긴 값 하나만 남고, 진 쪽은 그 값을 받는다. 값은 호출자가 봉하든 말든 그대로 둔다.
 */
@Service
public class DeploymentSecrets {

    private static final String OLD_ENTITY_ID = "deployment";

    public enum Name {
        MCP_OAUTH_SIGNING_KEY("mcpOAuthSigningKey", TextStoreEntityType.MCP_OAUTH_KEY, "signingKey"),
        RECOVERY_CODE_KEY("recoveryCodeKey", TextStoreEntityType.RECOVERY_CODE_KEY, "key"),
        RECOVERY_CODE_LEGACY_KEYS("recoveryCodeLegacyKeys", TextStoreEntityType.RECOVERY_CODE_KEY, "legacyKeys");

        private final String code;
        // 이 table 이 생기기 전에 값을 둔 text_store 칸 — 배포에 저장된 키라 바꾸지 않는다.
        private final TextStoreEntityType oldKind;
        private final String oldField;

        Name(String code, TextStoreEntityType oldKind, String oldField) {
            this.code = code;
            this.oldKind = oldKind;
            this.oldField = oldField;
        }
    }

    private final DeploymentSecretRepository repository;
    private final TextStoreService textStore;

    public DeploymentSecrets(DeploymentSecretRepository repository, TextStoreService textStore) {
        this.repository = repository;
        this.textStore = textStore;
    }

    /**
     * 이 table 에 없으면 옛 text_store 칸을 본다 — 있으면 이 table 로 옮기고 옛 칸은 지운다(평문 사본을 남기지 않는다).
     * 기동 변환이 아니라 읽을 때 옮기는 것은, 변환이 끝나기 전에 요청이 먼저 이 값을 읽어 새 값을 뽑아 버리면 이미 낸 서명·해시가
     * 모두 맞지 않게 되어서다. 호출 트랜잭션 밖에서 돈다 — 안에서 돌면 이긴 쪽의 값을 호출 트랜잭션의 낡은 스냅숏이 가린다.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<String> find(Name name) {
        Optional<String> stored = repository.findValue(name.code);
        if (stored.isPresent()) {
            return stored;
        }
        String old = textStore.read(name.oldKind, OLD_ENTITY_ID, name.oldField);
        if (old == null || old.isBlank()) {
            return Optional.empty();
        }
        String winner = insertIfAbsent(name, old);
        textStore.deleteByField(name.oldKind, OLD_ENTITY_ID, name.oldField);
        return Optional.of(winner);
    }

    /** 그 칸이 비어 있을 때만 {@code value} 를 넣고 칸에 남은 값을 돌려준다. {@code value} 는 4000자 이하여야 한다. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public String insertIfAbsent(Name name, String value) {
        try {
            repository.insert(name.code, value);
            return value;
        } catch (DataIntegrityViolationException raced) {
            return repository.findValue(name.code).orElseThrow(() -> raced);
        }
    }

    /** 있는 칸의 값을 바꾼다 — 같은 값을 봉해 다시 적는 호출자용이라 칸이 없으면 아무것도 하지 않는다. */
    @Transactional
    public void replace(Name name, String value) {
        repository.replace(name.code, value);
    }

    /** 지운 값이 있었으면 true. 옛 text_store 칸이 남았으면 그것도 지운다. */
    @Transactional
    public boolean delete(Name name) {
        boolean oldRemoved = textStore.deleteByField(name.oldKind, OLD_ENTITY_ID, name.oldField);
        return repository.deleteOne(name.code) > 0 || oldRemoved;
    }
}
