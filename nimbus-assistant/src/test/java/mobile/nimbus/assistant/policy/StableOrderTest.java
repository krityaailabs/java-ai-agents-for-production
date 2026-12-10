package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Incident 07 of section 25: the same question gave another answer after the documents were stored
 * again, and nothing in them had changed. Every ingestion gives each piece a new random id. Here two
 * ingestions of the same two pieces happen to give them their ids in the opposite order.
 */
@Testcontainers
class StableOrderTest {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"));

    static JdbcTemplate jdbc;

    static final String SAME_WORDS = "A paused plan keeps its number for up to three months.";

    @BeforeAll
    static void table() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        jdbc.execute("CREATE TABLE " + PolicyStoreConfig.TABLE + " (id uuid PRIMARY KEY, content text, metadata json)");
    }

    /** What one ingestion leaves: the same two pieces, under the ids this run gave them. */
    private static List<String> ingestAndAsk(String idOfA, String idOfB) {
        jdbc.update("DELETE FROM " + PolicyStoreConfig.TABLE);
        piece(idOfA, "pausing-a-plan.md");
        piece(idOfB, "travelling.md");
        return new KeywordSearch.InPostgres(jdbc).search("Can I pause my plan?", 1, Reader.CUSTOMER)
            .stream()
            .map(Hit::document)
            .toList();
    }

    private static void piece(String id, String document) {
        jdbc.update("INSERT INTO " + PolicyStoreConfig.TABLE + " VALUES (?::uuid, ?, ?::json)", id, SAME_WORDS,
                "{\"document\": \"" + document + "\", \"section\": \"1\", \"title\": \"t\", \"version\": \"1\", "
                        + "\"audience\": \"PUBLIC\", \"status\": \"CURRENT\"}");
    }

    @Test
    void twoPiecesWithTheSameRankComeInTheSameOrderAfterEveryIngestion() {
        List<String> monday = ingestAndAsk("ffffffff-0000-4000-8000-000000000001", "00000000-0000-4000-8000-000000000002");
        List<String> tuesday = ingestAndAsk("00000000-0000-4000-8000-000000000003", "ffffffff-0000-4000-8000-000000000004");

        assertThat(tuesday).isEqualTo(monday);
    }
}
