package com.daquv.quvi.service.columnprofile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShaping;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;

/**
 * Purpose: boundary — a column's collected values leave for a person's client only when that person could query the whole
 *          column and see it unmasked. An Access Rule on the statement (rows or columns narrowed, or the query refused), a
 *          mask on the column, a missing connection and a check that fails each answer no.
 *
 * Rule: DR-C3, CP-I5
 */
class ColumnValueReachTest {

    private static final String USER = "asker";
    private static final DbSource CONNECTION = DbSource.builder().id(10L).dbType(DbType.POSTGRESQL).build();
    private static final Location GRADE = Location.of(7L, null, "sales", "customer", "grade");

    private final UniverseService universes = mock(UniverseService.class);
    private final AccessShapingService access = mock(AccessShapingService.class);
    private final InformationSchemaService schemas = mock(InformationSchemaService.class);
    private final AccessShaper shaper = mock(AccessShaper.class);
    private final ColumnValueReach reach = new ColumnValueReach(universes, access, schemas);

    @BeforeEach
    void aPersonWithNoRuleOnTheColumn() {
        when(universes.dbConnectionForBinding(7L)).thenReturn(Optional.of(CONNECTION));
        shaping(AccessShaping.notApplied("SELECT 1"));
        when(access.shaperForConnection(CONNECTION, USER)).thenReturn(Optional.of(shaper));
        when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(
                Map.of("cust_nm", MaskFormat.FULL), Set.of("cust_nm")));
    }

    private void shaping(AccessShaping shaping) {
        when(access.shapeForConnection(anyString(), eq(CONNECTION), eq(USER), any(), anyString(), any()))
                .thenReturn(shaping);
    }

    @Test
    void aPersonWhoSeesTheWholeColumnGetsItsValues() {
        assertThat(reach.readableInFull(USER, GRADE)).isTrue();
    }

    @Test
    void anAccessRuleOnTheStatementWithholdsThem() {
        shaping(AccessShaping.shaped("SELECT 1", List.of(), List.of(), List.of(), Set.of()));
        assertThat(reach.readableInFull(USER, GRADE)).as("rows narrowed").isFalse();

        shaping(AccessShaping.rejected("denied"));
        assertThat(reach.readableInFull(USER, GRADE)).as("refused").isFalse();
    }

    @Test
    void aTableWithNoSchemaIsJudgedInTheDbSourcesDefaultSchema() {
        when(schemas.resolveSchema(null, CONNECTION)).thenReturn("shop");
        when(access.shapeForConnection(contains(" FROM shop.\"customer\" "), eq(CONNECTION), eq(USER), any(),
                anyString(), any())).thenReturn(AccessShaping.rejected("denied"));

        assertThat(reach.readableInFull(USER, Location.of(7L, null, null, "customer", "grade"))).isFalse();
    }

    @Test
    void aMaskedColumnWithholdsThem() {
        assertThat(reach.readableInFull(USER, Location.of(7L, null, "sales", "customer", "cust_nm"))).isFalse();
    }

    @Test
    void whatCannotBeCheckedIsWithheld() {
        assertThat(reach.readableInFull(USER, Location.of(8L, null, "sales", "customer", "grade")))
                .as("no connection").isFalse();

        when(access.shapeForConnection(anyString(), any(), anyString(), any(), anyString(), any()))
                .thenThrow(new IllegalStateException("down"));
        assertThat(reach.readableInFull(USER, GRADE)).as("the check failed").isFalse();
    }
}
