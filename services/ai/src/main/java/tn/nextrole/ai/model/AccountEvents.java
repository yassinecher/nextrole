package tn.nextrole.ai.model;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;

/** A deleted account leaves no trace here: its lines of usage go too. */
@Component
class AccountEvents implements EventHandler {

    private final JdbcClient jdbc;

    AccountEvents(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String type() {
        return Event.Types.USER_DELETED;
    }

    @Override
    public void handle(Event event) {
        UUID user = UUID.fromString(event.payload().get("userId").asString());
        jdbc.sql("delete from ai.usage where user_id = ?").param(user).update();
        jdbc.sql("delete from ai.interviews where user_id = ?").param(user).update();
        jdbc.sql("delete from ai.voice_sessions where user_id = ?").param(user).update();
        jdbc.sql("delete from ai.user_plans where user_id = ?").param(user).update();
    }
}
