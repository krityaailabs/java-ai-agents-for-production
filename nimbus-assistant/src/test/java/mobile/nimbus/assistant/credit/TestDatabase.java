package mobile.nimbus.assistant.credit;

import java.time.Duration;
import java.util.UUID;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/**
 * A database in memory with the assistant's own tables, for tests that need no Spring context.
 * It is H2 and not PostgreSQL: what depends on the database itself is tried against the real one.
 */
final class TestDatabase {

    private TestDatabase() {
    }

    /** A new, empty database for each caller, with the tables of schema.sql. */
    static DriverManagerDataSource fresh() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(source);
        return source;
    }

    static JdbcClient client() {
        return JdbcClient.create(fresh());
    }

    /** The proposals and their audit trail on a database of their own, as the service wires them. */
    /** What the screen of the service makes of a text: the only way to a request that the credit agent takes. */
    static mobile.nimbus.assistant.guard.Screened typed(String text) {
        return new mobile.nimbus.assistant.guard.Screen(500, 2000).request(1042, text);
    }

    /** The hand-overs on a database of their own. */
    static mobile.nimbus.assistant.guard.HandOvers handOvers() {
        return new mobile.nimbus.assistant.guard.HandOvers(client());
    }

    static Credits credits() {
        return credits(fresh());
    }

    /** The kill switches on a database of their own: all on, until a test presses one. */
    static mobile.nimbus.assistant.guard.Switches switches() {
        return new mobile.nimbus.assistant.guard.Switches(client(), Duration.ofSeconds(30), Duration.ofMillis(500));
    }

    static Credits credits(DriverManagerDataSource source) {
        JdbcClient jdbc = JdbcClient.create(source);
        return new Credits(jdbc, new DataSourceTransactionManager(source), new CreditAudit(jdbc), Duration.ofHours(72));
    }

}
