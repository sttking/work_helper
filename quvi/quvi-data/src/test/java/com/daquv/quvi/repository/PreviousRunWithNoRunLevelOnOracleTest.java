package com.daquv.quvi.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.Workflow;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/**
 * Purpose: boundary — 빈 문자열을 NULL 로 읽는 DB(Oracle)에서도 단계 없이 돈 run 은 단계 없이 돈 직전 완료 run 을
 * 찾는다 — version 이 있는 라인에서도, version 미지정 라인에서도. Spring context 없이 {@link EvalRun} 하나만 매핑해
 * repository 의 JPQL 을 Oracle 모드 H2 에서 돌린다.
 *
 * Rule: TI-I26
 */
class PreviousRunWithNoRunLevelOnOracleTest {

    private static final Long UNIVERSE = 990_081L;
    private static final Long VERSION = 7L;

    private static LocalContainerEntityManagerFactoryBean factoryBean;
    private static EntityManager em;
    private static EvalRunRepository runs;

    @BeforeAll
    static void bootOnOracleMode() {
        DataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:previous-run-no-level-oracle;DB_CLOSE_DELAY=-1;MODE=Oracle", "sa", "");
        factoryBean = new LocalContainerEntityManagerFactoryBean();
        factoryBean.setDataSource(ds);
        factoryBean.setManagedTypes(PersistenceManagedTypes.of(EvalRun.class.getName(), Universe.class.getName(),
                EvalRunResult.class.getName(), Workflow.class.getName()));
        factoryBean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factoryBean.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-drop"));
        factoryBean.afterPropertiesSet();
        EntityManagerFactory emf = factoryBean.getObject();
        em = emf.createEntityManager();
        runs = new JpaRepositoryFactory(em).getRepository(EvalRunRepository.class);
    }

    @AfterAll
    static void close() {
        em.close();
        factoryBean.destroy();
    }

    @Test
    void thisDatabaseReadsAnEmptyStringAsNull() {
        // 이 판이 Oracle 의 덫을 재현하지 못하면 아래 판정은 아무것도 지키지 못한다.
        Object emptyIsNull = em.createNativeQuery("SELECT CASE WHEN '' IS NULL THEN 1 ELSE 0 END FROM DUAL")
                .getSingleResult();
        assertThat(((Number) emptyIsNull).intValue()).isEqualTo(1);
    }

    @Test
    void aRunWithNoRunLevelFindsThePreviousRunThatHadNone() {
        Long noLevel = save(VERSION, null);
        Long low = save(VERSION, "low");
        Long noLevelAgain = save(VERSION, null);

        assertThat(runs.findPreviousOnNoPreset(UNIVERSE, VERSION, EvalRunStatus.COMPLETED, noLevelAgain,
                PageRequest.of(0, 1))).extracting(EvalRun::getId).containsExactly(noLevel);
        assertThat(runs.findPreviousOnPreset(UNIVERSE, VERSION, EvalRunStatus.COMPLETED, noLevelAgain, "low",
                PageRequest.of(0, 1))).extracting(EvalRun::getId).containsExactly(low);
    }

    @Test
    void onTheUnversionedLineTooARunWithNoRunLevelFindsThePreviousRunThatHadNone() {
        Long noLevel = save(null, null);
        save(null, "high");
        Long noLevelAgain = save(null, null);

        assertThat(runs.findPreviousOnNoPresetWithoutVersion(UNIVERSE, EvalRunStatus.COMPLETED, noLevelAgain,
                PageRequest.of(0, 1))).extracting(EvalRun::getId).containsExactly(noLevel);
    }

    private static Long save(Long versionId, String effortPreset) {
        EvalRun run = EvalRun.builder().universeId(UNIVERSE).versionId(versionId).startedAt(LocalDateTime.now())
                .status(EvalRunStatus.COMPLETED).totalCount(0).passCount(0).failCount(0)
                .effortPreset(effortPreset).build();
        em.getTransaction().begin();
        em.persist(run);
        em.getTransaction().commit();
        return run.getId();
    }
}
