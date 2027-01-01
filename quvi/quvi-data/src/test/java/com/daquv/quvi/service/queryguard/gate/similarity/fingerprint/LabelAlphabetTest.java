package com.daquv.quvi.service.queryguard.gate.similarity.fingerprint;

import com.daquv.quvi.sqlast.Expression;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.util.List;
import java.util.TreeSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 지문의 알파벳은 파서가 아니라 우리가 소유한다. 표 밖의 node 가 지문에
 * 섞이면 그 주장이 거짓이 된다.
 *
 * <p>이 게이트는 <b>망가져도 아무것도 실패시키지 않는다</b> — 통과·차단할 질의만 조용히 뒤바뀐다.
 * 그래서 알파벳이 소리 없이 달라지는 길을 여기서 막는다: node 클래스를 하나 늘리면 그 이름이
 * 표에 없어 여기서 걸리고, 이름을 바꾸거나 지우면 표에서 사라진 이름이 여기서 걸린다.
 *
 * <p>표를 고치는 순간 그 node 를 쓰는 pool 전량이 재색인 대상이 된다는 것을 <b>diff 로 보이는 것</b>이
 * 표를 파서에서 떼어낸 이유다.
 */
@DisplayName("지문 알파벳 — 파서 node 전수성")
class LabelAlphabetTest {

    private static final String NODES = "com.daquv.quvi.sqlast.exp";

    @Test
    @DisplayName("파서의 node 클래스가 전부 표에 있다")
    void everyParserNodeIsOwned() {
        Set<String> missing = new TreeSet<>(parserNodeNames());
        missing.removeAll(LabelAlphabet.ownedClasses());

        assertThat(missing)
                .as("이 node 는 지문에 %s 접두를 달고 섞인다 — 표에 넣고, pool 재색인을 함께 판단한다",
                        LabelAlphabet.UNOWNED_PREFIX)
                .isEmpty();
    }

    @Test
    @DisplayName("표에 파서가 더 이상 내지 않는 이름이 남아 있지 않다")
    void tableCarriesNoGhosts() {
        Set<String> ghosts = new TreeSet<>(LabelAlphabet.ownedClasses());
        ghosts.removeAll(parserNodeNames());

        assertThat(ghosts)
                .as("파서가 내지 않는 이름 — 이름이 바뀌었거나 node 가 사라졌다. 어느 쪽이든 그 라벨을 쓰던 pool 이 갈린다")
                .isEmpty();
    }

    @Test
    @DisplayName("표에 없는 이름은 접두를 달고 통과한다 — 게이트가 멈추지 않게")
    void unownedNamesPassWithPrefix() {
        assertThat(LabelAlphabet.labelFor("Select")).isEqualTo("Select");
        assertThat(LabelAlphabet.labelFor("NoSuchNode"))
                .isEqualTo(LabelAlphabet.UNOWNED_PREFIX + "NoSuchNode");
    }

    private static Set<String> parserNodeNames() {
        JavaClasses classes = new ClassFileImporter().importPackages(NODES);
        Set<String> names = new TreeSet<>();
        for (JavaClass node : classes) {
            if (node.isInterface() || !node.isAssignableTo(Expression.class)) {
                continue;
            }
            names.add(labelOf(node));
        }
        assertThat(names).as("파서 node 를 하나도 못 읽었다 — 패키지 이름이 바뀌었나").isNotEmpty();
        return names;
    }

    // 지문 라벨은 클래스 이름이 아니라 node.kind() 로 만든다 — 클래스 이름을 바꿔도 kind() 가 옛 이름을 지키면 라벨은 그대로다.
    // 추상 클래스는 인스턴스가 없어 지문에 서지 않으므로 클래스 이름을 그대로 둔다.
    private static String labelOf(JavaClass node) {
        if (node.getModifiers().contains(JavaModifier.ABSTRACT)) {
            return node.getSimpleName();
        }
        try {
            Constructor<? extends Expression> constructor =
                    node.reflect().asSubclass(Expression.class).getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance().kind();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(node.getName() + " 의 kind() 를 읽지 못했다", e);
        }
    }

    /** 파서를 안 거치고도 라벨 규칙이 지켜지는지 — 표가 항등이라는 주장 자체의 확인. */
    @Test
    @DisplayName("표는 전부 항등이다")
    void tableIsIdentity() {
        List<String> renamed = LabelAlphabet.ownedClasses().stream()
                .filter(name -> !name.equals(LabelAlphabet.labelFor(name)))
                .sorted()
                .toList();

        assertThat(renamed)
                .as("항등이 아닌 항목이 생겼다 — 의도한 것이라면 그 node 를 쓰는 pool 을 재색인해야 한다")
                .isEmpty();
    }
}
