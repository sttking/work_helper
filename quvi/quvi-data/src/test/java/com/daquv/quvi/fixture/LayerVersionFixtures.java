package com.daquv.quvi.fixture;

import com.daquv.quvi.entity.LayerVersion;
import org.springframework.test.util.ReflectionTestUtils;

/** 저장된 것처럼 versionId 가 달린 LayerVersion — id 는 저장 시점에 발급되고 setter 가 없어 test 에서만 심는다. */
public final class LayerVersionFixtures {

    private LayerVersionFixtures() {
    }

    public static LayerVersion withId(Long versionId, String branchName) {
        return withId(versionId, LayerVersion.builder().branchName(branchName).build());
    }

    /** 받은 {@code version} 에 id 를 심고 같은 객체를 돌려준다. */
    public static LayerVersion withId(Long versionId, LayerVersion version) {
        ReflectionTestUtils.setField(version, "versionId", versionId);
        return version;
    }
}
