package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.policy.PolicyIndex.How;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The retrieval sheet as a test. It runs the search by meaning only, because that is the kind of
 * search that needs no database. A change to the documents, to the way they are cut or to the
 * embedding model that makes the search worse fails here, before anybody reads a wrong answer.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18118" })
class RetrievalCheckReplayTest {

    @Autowired
    PolicyIndex index;

    @Autowired
    RetrievalCheck check;

    @Test
    void theSearchByMeaningFindsTheRightPieceAsOftenAsWhenWeMeasuredIt() {
        this.index.ingest();

        RetrievalCheck.Result result = this.check.run(How.VECTOR, 4);

        assertThat(result.questions()).isEqualTo(25);
        // Measured: first for 20, in the list for 22. The three questions it misses are about bill codes.
        assertThat(result.first()).isGreaterThanOrEqualTo(20);
        assertThat(result.inList()).isGreaterThanOrEqualTo(22);
        assertThat(result.lines()).filteredOn(line -> line.place() == 0)
            .allMatch(line -> line.expected().document().equals("bill-codes"));
    }
}
