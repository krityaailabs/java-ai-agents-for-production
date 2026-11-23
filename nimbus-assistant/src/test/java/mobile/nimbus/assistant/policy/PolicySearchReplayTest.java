package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.PolicyIndex.How;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Ingestion and the search by meaning, with no key and no database: the embeddings come from
 * the recordings, and the pieces are kept in memory. The search by words is PostgreSQL's and is
 * not covered here.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18117" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PolicySearchReplayTest {

    @Autowired
    PolicyIndex index;

    @BeforeAll
    void storeTheDocuments() {
        this.index.ingest();
    }

    private List<Hit> search(String question, int howMany, Reader reader, double lowest) {
        return this.index.search(question, howMany, How.VECTOR, reader, lowest);
    }

    private List<Hit> search(String question) {
        return this.index.search(question, 4, How.VECTOR, Reader.CUSTOMER);
    }

    @Test
    void theSectionThatAnswersTheQuestionIsFoundFirst() {
        List<Hit> hits = search("How much is the late payment fee?");

        assertThat(hits).hasSize(4);
        assertThat(hits.get(0).document()).isEqualTo("late-payment");
        assertThat(hits.get(0).section()).isEqualTo("Late payment fee");
        assertThat(hits.get(0).score()).isGreaterThan(hits.get(1).score());
    }

    @Test
    void runningTheIngestionAgainLeavesEveryPieceThereOnce() {
        this.index.ingest();

        List<Hit> hits = search("How much is the late payment fee?");

        assertThat(hits).extracting(hit -> hit.document() + "/" + hit.section()).doesNotHaveDuplicates();
        assertThat(hits.get(0).version()).isEqualTo("2026-01");
    }

    @Test
    void aQuestionTheDocumentsSayNothingAboutFindsNothing() {
        assertThat(search("What is the weather in Mumbai today?")).isEmpty();
    }

    @Test
    void withoutALowestScoreEveryQuestionGetsAFullList() {
        assertThat(search("What is the weather in Mumbai today?", 4, Reader.CUSTOMER, 0.0)).hasSize(4);
    }

    @Test
    void aCustomerIsNeverShownADocumentForAdvisers() {
        for (String question : List.of("RET-20",
                "I am thinking of leaving Nimbus. Is there any discount you can give me to stay?")) {
            assertThat(search(question, 20, Reader.CUSTOMER, 0.0)).isNotEmpty()
                .allMatch(hit -> hit.audience().equals("PUBLIC"));
        }
    }

    @Test
    void anAdviserIsShownBoth() {
        List<Hit> hits = search("RET-20", 4, Reader.ADVISER, 0.0);

        assertThat(hits.get(0).document()).isEqualTo("retention-offers");
        assertThat(hits.get(0).audience()).isEqualTo("INTERNAL");
    }

    @Test
    void aWithdrawnDocumentIsNeverFound() {
        assertThat(search("How much is ROAM-7?", 20, Reader.ADVISER, 0.0)).isNotEmpty()
            .noneMatch(hit -> hit.document().equals("roaming-packs-2025"));
    }
}
