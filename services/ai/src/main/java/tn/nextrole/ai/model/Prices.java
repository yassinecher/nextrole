package tn.nextrole.ai.model;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Versioned prices (§8). A new price closes the open version of the same provider and model and opens another one from
 * now: lines already written keep the version they were computed with. A version is never changed nor deleted.
 */
@Repository
public class Prices {

    public record Version(UUID id, String provider, String model, String unit, BigDecimal inputPer1m, BigDecimal outputPer1m,
                          BigDecimal cachedPer1m, BigDecimal unitPrice, OffsetDateTime validFrom, OffsetDateTime validTo,
                          String source) {
    }

    public record NewPrice(String provider, String model, String unit, BigDecimal inputPer1m, BigDecimal outputPer1m,
                           BigDecimal cachedPer1m, BigDecimal unitPrice, String source) {
    }

    private final JdbcClient jdbc;

    Prices(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Version> all() {
        return jdbc.sql("select * from ai.prices order by lower(provider), model, valid_from desc")
                .query((rs, n) -> new Version(rs.getObject("id", UUID.class), rs.getString("provider"), rs.getString("model"),
                        rs.getString("unit"), rs.getBigDecimal("input_per_1m"), rs.getBigDecimal("output_per_1m"),
                        rs.getBigDecimal("cached_per_1m"), rs.getBigDecimal("unit_price"),
                        rs.getObject("valid_from", OffsetDateTime.class), rs.getObject("valid_to", OffsetDateTime.class),
                        rs.getString("source")))
                .list();
    }

    /** The open version, if any. */
    public java.util.Optional<Version> current(String provider, String model) {
        return all().stream().filter(v -> v.validTo() == null && v.provider().equalsIgnoreCase(provider) && v.model().equals(model))
                .findFirst();
    }

    /**
     * Opens a new version from now; the same figures as the open version change nothing (an admin saving a page twice).
     * @return the id of the version in force after the call
     */
    public UUID set(NewPrice p, UUID by) {
        java.util.Optional<Version> open = current(p.provider(), p.model());
        if (open.isPresent() && same(open.get(), p)) {
            return open.get().id();
        }
        OffsetDateTime now = OffsetDateTime.now();
        open.ifPresent(v -> jdbc.sql("update ai.prices set valid_to = ? where id = ? and valid_to is null").params(now, v.id()).update());
        return jdbc.sql("""
                        insert into ai.prices (provider, model, unit, input_per_1m, output_per_1m, cached_per_1m, unit_price, valid_from,
                                               source, created_by)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(p.provider(), p.model(), p.unit(), p.inputPer1m(), p.outputPer1m(), p.cachedPer1m(), p.unitPrice(), now,
                        p.source(), by)
                .query(UUID.class).single();
    }

    private static boolean same(Version v, NewPrice p) {
        return v.unit().equals(p.unit()) && eq(v.inputPer1m(), p.inputPer1m()) && eq(v.outputPer1m(), p.outputPer1m())
                && eq(v.cachedPer1m(), p.cachedPer1m()) && eq(v.unitPrice(), p.unitPrice());
    }

    private static boolean eq(BigDecimal a, BigDecimal b) {
        return Objects.equals(a == null ? null : a.stripTrailingZeros(), b == null ? null : b.stripTrailingZeros());
    }
}
