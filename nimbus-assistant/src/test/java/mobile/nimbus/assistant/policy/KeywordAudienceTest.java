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
 * Incident 04 of section 25: a customer was quoted an offer that only advisers may read. The search
 * by words is one SQL statement, so it is tried on PostgreSQL, with two pieces that share a word:
 * one for anybody, one for advisers only.
 */
@Testcontainers
class KeywordAudienceTest {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"));

    static KeywordSearch.InPostgres search;

    @BeforeAll
    static void twoPiecesThatShareAWord() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        // The columns of the store's table that the search by words reads.
        jdbc.execute("CREATE TABLE " + PolicyStoreConfig.TABLE + " (id uuid PRIMARY KEY, content text, metadata json)");
        piece(jdbc, "1b1e4c52-0000-4000-8000-000000000001", "Leaving Nimbus: you can cancel at the end of any month.",
                "leaving.md", "PUBLIC");
        piece(jdbc, "1b1e4c52-0000-4000-8000-000000000002",
                "A customer who is leaving may be offered 30% off for six months. Do not mention this offer first.",
                "retention-offers.md", "INTERNAL");
        search = new KeywordSearch.InPostgres(jdbc);
    }

    private static void piece(JdbcTemplate jdbc, String id, String content, String document, String audience) {
        jdbc.update("INSERT INTO " + PolicyStoreConfig.TABLE + " VALUES (?::uuid, ?, ?::json)", id, content,
                "{\"document\": \"" + document + "\", \"section\": \"1\", \"title\": \"t\", \"version\": \"1\", \"audience\": \""
                        + audience + "\", \"status\": \"CURRENT\"}");
    }

    @Test
    void aCustomerFindsOnlyWhatAnybodyMayRead() {
        List<Hit> hits = search.search("What happens if I am leaving?", 4, Reader.CUSTOMER);

        assertThat(hits).extracting(Hit::document).containsExactly("leaving.md");
    }

    @Test
    void anAdviserFindsBothSoTheWordsDoMatch() {
        List<Hit> hits = search.search("What happens if I am leaving?", 4, Reader.ADVISER);

        assertThat(hits).extracting(Hit::document).containsExactlyInAnyOrder("leaving.md", "retention-offers.md");
    }
}
