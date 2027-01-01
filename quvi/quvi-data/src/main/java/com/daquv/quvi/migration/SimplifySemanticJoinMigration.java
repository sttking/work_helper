package com.daquv.quvi.migration;

import com.daquv.quvi.service.sl.expr.JoinExprSynthesizer;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.SetupException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import lombok.extern.slf4j.Slf4j;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

@Slf4j
public class SimplifySemanticJoinMigration implements CustomTaskChange {

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        String selectSql =
                "SELECT join_id, from_model_name, to_model_name, left_column, right_column, expr " +
                "FROM quvi_semantic_join";
        String updateSql = "UPDATE quvi_semantic_join SET expr = ? WHERE join_id = ?";
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(selectSql);
             PreparedStatement ps = conn.prepareStatement(updateSql)) {
            int batched = 0;
            while (rs.next()) {
                long joinId = rs.getLong("join_id");
                String synth = JoinExprSynthesizer.synthesize(
                        rs.getString("from_model_name"),
                        rs.getString("to_model_name"),
                        rs.getString("left_column"),
                        rs.getString("right_column"));
                String newExpr = JoinExprSynthesizer.combine(synth, rs.getString("expr"));
                if (newExpr == null) continue;

                ps.setString(1, newExpr);
                ps.setLong(2, joinId);
                ps.addBatch();
                batched++;
                if (batched % 500 == 0) {
                    ps.executeBatch();
                }
            }
            if (batched % 500 != 0) {
                ps.executeBatch();
            }
            log.info("[SimplifySemanticJoin] 완료 - joins={}", batched);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to simplify semantic join expr", e);
        }
    }

    @Override
    public String getConfirmationMessage() {
        return "SemanticJoin 4-tuple → single expr simplified";
    }

    @Override
    public void setUp() throws SetupException {
    }

    @Override
    public void setFileOpener(ResourceAccessor resourceAccessor) {
    }

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors();
    }
}
