package com.daquv.quvi.service.listfolder;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.scheduler.NamedLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 목록의 폴더가 누구의 것이고 누가 고치는가는 목록마다 정해져 있다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>사람 목록의 폴더는 배포 전체를 보는 사람만 읽는다 — 범위 안의 사람만 보는 Universe Admin 에게는 닫혀 있다.</li>
 *   <li>Document Query 의 폴더는 Document 탭을 읽는 사람이 읽고, Semantic Layer 를 고칠 수 있는 사람만 고친다 — Editor 가
 *       아닌 Universe Admin·System Admin 은 읽기만 한다.</li>
 *   <li>배포의 목록(API Key 등)은 폴더가 배포에 한 벌이다.</li>
 *   <li>Code Mapping 의 폴더는 그 목록을 읽는 Auditor 도 읽지만 고치지는 못한다.</li>
 *   <li>Code Mapping 의 배치는 Column Hint 를 따르고, 다른 Version 에만 있는 것도 넣을 수 있는 항목이다.</li>
 *   <li>Saved SQL 의 폴더는 사람마다이고, 지금 보이지 않는 항목의 배치를 씻지 않는다.</li>
 * </ul>
 *
 * Rule: LF-I2, LF-I3, LF-A1, LF-A2
 */
class ListFolderScopesTest {

    private static final Long UNIVERSE = 7L;
    private static final String ME = "user1";

    private CodeMappingRepository codeMappings;
    private ListFolderScopes scopes;

    @BeforeEach
    void setUp() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(ME)).thenReturn(UNIVERSE);
        codeMappings = mock(CodeMappingRepository.class);
        scopes = new ListFolderScopes(settings, mock(NamedLock.class), mock(DocumentQueryRepository.class), codeMappings,
                mock(UserRepository.class), mock(ApiKeyRepository.class), mock(DbSourceRepository.class),
                mock(RemoteMcpServerRepository.class), mock(SavedSqlRepository.class));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(QuviRole... roles) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createUser(ME),
                roles.length == 0 ? EnumSet.noneOf(QuviRole.class) : EnumSet.of(roles[0], roles));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private static CodeMapping mapping(String columnHint) {
        CodeMapping m = mock(CodeMapping.class);
        when(m.getColumnHint()).thenReturn(columnHint);
        return m;
    }

    @Test
    void peopleFoldersAreClosedToAUniverseAdmin() {
        signIn(QuviRole.UNIVERSE_ADMIN);
        assertThatThrownBy(() -> scopes.scopeOf(FolderedList.USER, ME, false)).isInstanceOf(BusinessException.class);

        signIn(QuviRole.ACCESS_ADMIN);
        assertThat(scopes.scopeOf(FolderedList.USER, ME, false).owner()).isEqualTo(ListFolderService.deployment());
    }

    @Test
    void documentQueryFoldersAreChangedOnlyByWhoeverMayEditTheSemanticLayer() {
        for (QuviRole operator : List.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN)) {
            signIn(operator);
            assertThat(scopes.scopeOf(FolderedList.DOCUMENT_QUERY, ME, false).owner()).isEqualTo(ListFolderService.universe(UNIVERSE));
            assertThatThrownBy(() -> scopes.scopeOf(FolderedList.DOCUMENT_QUERY, ME, true)).isInstanceOf(BusinessException.class);
        }

        signIn(QuviRole.SL_EDITOR);
        assertThat(scopes.scopeOf(FolderedList.DOCUMENT_QUERY, ME, true).owner()).isEqualTo(ListFolderService.universe(UNIVERSE));
    }

    @Test
    void aDeploymentListHasOneSetOfFolders() {
        signIn(QuviRole.SYSTEM_ADMIN);
        assertThat(scopes.scopeOf(FolderedList.API_KEY, ME, true).owner()).isEqualTo(ListFolderService.deployment());
        assertThat(scopes.scopeOf(FolderedList.DB_SOURCE, ME, true).owner()).isEqualTo(ListFolderService.deployment());
    }

    @Test
    void codeMappingFoldersAreReadButNotChangedByAnAuditor() {
        signIn(QuviRole.AUDITOR);
        assertThat(scopes.scopeOf(FolderedList.CODE_MAPPING, ME, false).owner()).isEqualTo(ListFolderService.universe(UNIVERSE));
        assertThatThrownBy(() -> scopes.scopeOf(FolderedList.CODE_MAPPING, ME, true)).isInstanceOf(BusinessException.class);

        for (QuviRole curator : List.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.SL_EDITOR)) {
            signIn(curator);
            assertThat(scopes.scopeOf(FolderedList.CODE_MAPPING, ME, true).owner()).isEqualTo(ListFolderService.universe(UNIVERSE));
        }
    }

    @Test
    void codeMappingPlacementsFollowTheColumnHintAcrossVersions() {
        signIn(QuviRole.SL_EDITOR);
        // main 과 Branch 에 같은 Column Hint 가 행 둘로 있고, 하나는 Branch 에만 있다.
        List<CodeMapping> rows = List.of(mapping("dept_cd"), mapping("dept_cd"), mapping("grade_cd"));
        when(codeMappings.findByUniverseId(UNIVERSE)).thenReturn(rows);

        ListFolderService.Scope scope = scopes.scopeOf(FolderedList.CODE_MAPPING, ME, true);

        assertThat(scope.owner()).isEqualTo(ListFolderService.universe(UNIVERSE));
        assertThat(scope.items().get()).containsExactlyInAnyOrder("dept_cd", "grade_cd");
    }

    @Test
    void savedSqlFoldersArePersonalAndKeepWhatIsOutOfSight() {
        signIn();
        ListFolderService.Scope scope = scopes.scopeOf(FolderedList.SAVED_SQL, ME, true);

        assertThat(scope.owner()).isEqualTo(ListFolderService.person(ME));
        assertThat(scope.washMissingItems()).isFalse();
    }
}
