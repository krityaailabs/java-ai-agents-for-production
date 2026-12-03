package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;

import javax.sql.DataSource;

import mobile.nimbus.lines.LineEvents.Event;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * What we read from the old database, tried against a PostgreSQL that was made from the scripts
 * in db/init, as the real one was. It is also the contract with that database: the columns we
 * rely on, and what this service's user may and may not do.
 */
@Testcontainers
class LineEventsTest {

    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"))
        .withDatabaseName("nimbus")
        .withUsername("nimbus")
        .withPassword("nimbus-local")
        .withCopyFileToContainer(MountableFile.forHostPath("../db/init"), "/docker-entrypoint-initdb.d");

    /** The database as this service sees it: with the user of application.properties. */
    static JdbcClient asTheToolsServer;

    /** The database as its owner sees it, for the rows that a test adds. */
    static JdbcClient asTheOwner;

    @BeforeAll
    static void connect() {
        asTheToolsServer = JdbcClient.create(as("nimbus_tools_ro", "tools-local"));
        asTheOwner = JdbcClient.create(as("nimbus", "nimbus-local"));
    }

    private static DataSource as(String user, String password) {
        return new DriverManagerDataSource(DATABASE.getJdbcUrl(), user, password);
    }

    @Test
    void theNewestEventOfANumberIsRead() {
        assertThat(new LineEvents(asTheToolsServer).last("+915550101105"))
            .contains(new Event("BR", "NP", LocalDateTime.parse("2026-10-21T02:10:00")));
        // This number was barred and the bar was lifted. The newest entry is the lifting.
        assertThat(new LineEvents(asTheToolsServer).last("+915550101163")).map(Event::evtCd).contains("UB");
    }

    @Test
    void aNumberWithNoEventsIsEmpty() {
        assertThat(new LineEvents(asTheToolsServer).last("+915550101042")).isEmpty();
    }

    @Test
    void twoEventsOfTheSameSecondAreAlwaysReadInTheSameOrder() {
        asTheOwner.sql("""
                INSERT INTO ln_evt (evt_id, msisdn, evt_cd, rsn_cd, evt_ts, usr_id, rmk) VALUES
                 (7901, '+915550109999', 'BR', 'NP', '2026-11-01 02:10:00', 'BATCH', NULL),
                 (7902, '+915550109999', 'UB', NULL, '2026-11-01 02:10:00', 'BATCH', NULL)
                ON CONFLICT (evt_id) DO NOTHING""").update();

        for (int n = 0; n < 5; n++) {
            assertThat(new LineEvents(asTheToolsServer).last("+915550109999")).map(Event::evtCd).contains("UB");
        }
    }

    @Test
    void theViewHasTheColumnsWeRelyOnAndNoRemarks() {
        List<String> columns = asTheOwner
            .sql("SELECT column_name || ' ' || data_type FROM information_schema.columns WHERE table_name = 'line_events_for_tools' ORDER BY ordinal_position")
            .query(String.class)
            .list();

        assertThat(columns).containsExactly("evt_id integer", "msisdn character varying", "evt_cd character", "rsn_cd character",
                "evt_ts timestamp without time zone");
    }

    @Test
    void thisServicesUserCannotReadTheTableBehindTheView() {
        assertThatThrownBy(() -> asTheToolsServer.sql("SELECT rmk FROM ln_evt").query(String.class).list())
            .rootCause()
            .hasMessageContaining("permission denied for table ln_evt");
    }

    @Test
    void thisServicesUserCannotReadAnyOtherTableAndCannotWrite() {
        assertThatThrownBy(() -> asTheToolsServer.sql("SELECT cust_nm FROM cust_mst").query(String.class).list())
            .rootCause()
            .hasMessageContaining("permission denied for table cust_mst");
        assertThatThrownBy(() -> asTheToolsServer.sql("DELETE FROM line_events_for_tools").update())
            .rootCause()
            .hasMessageContaining("permission denied");
    }

    @Test
    void thisServicesUserCannotCreateATableOrATemporaryTable() {
        assertThatThrownBy(() -> asTheToolsServer.sql("CREATE TABLE mine (x int)").update())
            .rootCause()
            .hasMessageContaining("permission denied for schema public");
        assertThatThrownBy(() -> asTheToolsServer.sql("CREATE TEMPORARY TABLE mine (x int)").update())
            .rootCause()
            .hasMessageContaining("permission denied to create temporary tables");
    }

}
