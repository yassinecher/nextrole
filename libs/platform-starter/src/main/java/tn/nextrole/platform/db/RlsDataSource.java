package tn.nextrole.platform.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.ActorContext;

/**
 * Every connection handed out says who it works for ({@code app.user_id}, {@code app.role}), so the
 * row-level security policies of Postgres apply to every query, whatever the code above does.
 * Pooled connections are reused, so both values are written at every checkout.
 */
public class RlsDataSource extends DelegatingDataSource implements AutoCloseable {

    static final String SET = "select set_config('app.user_id', ?, false), set_config('app.role', ?, false)";

    public RlsDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return prepare(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return prepare(super.getConnection(username, password));
    }

    private static Connection prepare(Connection connection) throws SQLException {
        Actor actor = ActorContext.current();
        try (PreparedStatement statement = connection.prepareStatement(SET)) {
            statement.setString(1, actor.userId() == null ? "" : actor.userId().toString());
            statement.setString(2, actor.role());
            statement.execute();
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
        return connection;
    }

    /** Re-applies an actor on the connection already bound to the current transaction. */
    static void apply(JdbcTemplate jdbc, Actor actor) {
        jdbc.query(SET, rs -> { }, actor.userId() == null ? "" : actor.userId().toString(), actor.role());
    }

    @Override
    public void close() throws Exception {
        if (getTargetDataSource() instanceof AutoCloseable closeable) {
            closeable.close();
        }
    }
}
