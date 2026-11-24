package tn.nextrole.ai.model;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL on the providers, models, chains and settings. RLS: the admin and the system only. */
@Repository
public class Catalog {

    public record Provider(UUID id, String name, String baseUrl, byte[] keySealed, String keyHint,
                           OffsetDateTime keyChangedAt, boolean enabled) {
    }

    public record Model(UUID id, UUID providerId, String model, BigDecimal inputPer1m, BigDecimal outputPer1m,
                        boolean enabled) {

        public boolean free() {
            return inputPer1m.signum() == 0 && outputPer1m.signum() == 0;
        }
    }

    public record Settings(int dailyCallsPerUser, BigDecimal monthlyBudgetUsd) {
    }

    private final JdbcClient jdbc;

    Catalog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Provider> providers() {
        return jdbc.sql("select * from ai.providers order by created_at").query(Catalog::provider).list();
    }

    public Optional<Provider> provider(UUID id) {
        return jdbc.sql("select * from ai.providers where id = ?").param(id).query(Catalog::provider).optional();
    }

    public UUID insertProvider(UUID id, String name, String baseUrl) {
        jdbc.sql("insert into ai.providers (id, name, base_url) values (?, ?, ?)").params(id, name, baseUrl).update();
        return id;
    }

    public void updateProvider(UUID id, String name, String baseUrl, Boolean enabled) {
        jdbc.sql("""
                        update ai.providers set name = coalesce(?, name), base_url = coalesce(?, base_url),
                        enabled = coalesce(?, enabled), updated_at = now() where id = ?""")
                .params(name, baseUrl, enabled, id)
                .update();
    }

    public void setKey(UUID id, byte[] sealed, String hint) {
        jdbc.sql("update ai.providers set key_sealed = ?, key_hint = ?, key_changed_at = now(), updated_at = now() where id = ?")
                .params(sealed, hint, id)
                .update();
    }

    public int deleteProvider(UUID id) {
        return jdbc.sql("delete from ai.providers where id = ?").param(id).update();
    }

    public List<Model> models() {
        return jdbc.sql("select * from ai.models order by created_at").query(Catalog::model).list();
    }

    public UUID insertModel(UUID providerId, String model, BigDecimal in, BigDecimal out) {
        return jdbc.sql("""
                        insert into ai.models (provider_id, model, input_per_1m, output_per_1m)
                        values (?, ?, ?, ?) returning id""")
                .params(providerId, model, in, out)
                .query(UUID.class)
                .single();
    }

    public int updateModel(UUID id, Boolean enabled, BigDecimal in, BigDecimal out) {
        return jdbc.sql("""
                        update ai.models set enabled = coalesce(?, enabled), input_per_1m = coalesce(?, input_per_1m),
                        output_per_1m = coalesce(?, output_per_1m) where id = ?""")
                .params(enabled, in, out, id)
                .update();
    }

    public int deleteModel(UUID id) {
        return jdbc.sql("delete from ai.models where id = ?").param(id).update();
    }

    /** task → model ids, first one first. */
    public Map<String, List<UUID>> chains() {
        Map<String, List<UUID>> out = new LinkedHashMap<>();
        jdbc.sql("select task, model_ids from ai.chains order by task").query((rs, n) -> {
            out.put(rs.getString("task"), uuids(rs.getArray("model_ids")));
            return null;
        }).list();
        return out;
    }

    public void setChain(String task, List<UUID> modelIds) {
        jdbc.sql("""
                        insert into ai.chains (task, model_ids) values (?, cast(? as uuid[]))
                        on conflict (task) do update set model_ids = excluded.model_ids, updated_at = now()""")
                .params(task, "{" + String.join(",", modelIds.stream().map(UUID::toString).toList()) + "}")
                .update();
    }

    public void deleteChain(String task) {
        jdbc.sql("delete from ai.chains where task = ?").param(task).update();
    }

    public Settings settings() {
        return jdbc.sql("select daily_calls_per_user, monthly_budget_usd from ai.settings")
                .query((rs, n) -> new Settings(rs.getInt(1), rs.getBigDecimal(2)))
                .single();
    }

    public void setSettings(int dailyCalls, BigDecimal monthlyBudget) {
        jdbc.sql("update ai.settings set daily_calls_per_user = ?, monthly_budget_usd = ?, updated_at = now()")
                .params(dailyCalls, monthlyBudget)
                .update();
    }

    private static Provider provider(ResultSet rs, int n) throws SQLException {
        return new Provider(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("base_url"),
                rs.getBytes("key_sealed"), rs.getString("key_hint"),
                rs.getObject("key_changed_at", OffsetDateTime.class), rs.getBoolean("enabled"));
    }

    private static Model model(ResultSet rs, int n) throws SQLException {
        return new Model(rs.getObject("id", UUID.class), rs.getObject("provider_id", UUID.class), rs.getString("model"),
                rs.getBigDecimal("input_per_1m"), rs.getBigDecimal("output_per_1m"), rs.getBoolean("enabled"));
    }

    private static List<UUID> uuids(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        Object raw = array.getArray();
        List<UUID> out = new ArrayList<>();
        for (Object o : (Object[]) raw) {
            out.add(o instanceof UUID u ? u : UUID.fromString(o.toString()));
        }
        return out;
    }
}
