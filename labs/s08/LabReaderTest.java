package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.PolicyIndex.How;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The lab of section 8. Copy this file to
 * nimbus-assistant/src/test/java/mobile/nimbus/assistant/policy/ and copy
 * labs/s08/supervisor-approvals.md to docs/policies/. The test does not compile until there is a
 * third reader, and it does not pass until a misspelled audience is rejected.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18120" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LabReaderTest {

    private static final String QUESTION = "Who can approve a goodwill credit of more than 500 rupees?";

    @Autowired
    PolicyIndex index;

    @BeforeAll
    void storeTheDocuments() {
        this.index.ingest();
    }

    private List<Hit> search(String question, Reader reader) {
        return this.index.search(question, 20, How.VECTOR, reader, 0.0);
    }

    @Test
    void aSupervisorFindsTheDocumentForSupervisors() {
        assertThat(search(QUESTION, Reader.SUPERVISOR).get(0).document()).isEqualTo("supervisor-approvals");
    }

    @Test
    void anAdviserDoesNotButStillFindsTheDocumentsForAdvisers() {
        List<Hit> hits = search(QUESTION, Reader.ADVISER);

        assertThat(hits).noneMatch(hit -> hit.document().equals("supervisor-approvals"));
        assertThat(hits).anyMatch(hit -> hit.document().equals("adviser-dispute-guide"));
    }

    @Test
    void aCustomerFindsPublicDocumentsOnly() {
        assertThat(search(QUESTION, Reader.CUSTOMER)).isNotEmpty().allMatch(hit -> hit.audience().equals("PUBLIC"));
    }

    @Test
    void aSupervisorSeesEverythingAnAdviserSees() {
        assertThat(search("RET-20", Reader.SUPERVISOR).get(0).document()).isEqualTo("retention-offers");
    }

    @Test
    void aDocumentWithAMisspelledAudienceIsRejectedAndNotQuietlyHiddenFromEverybody() {
        String file = """
                ---
                id: typo
                title: A document with a typing mistake
                audience: INTERNL
                version: 1
                effective: 2026-01-01
                status: CURRENT
                ---
                # A document with a typing mistake

                Nobody would ever find this text, and nobody would be told.
                """;

        assertThatThrownBy(() -> PolicyDocument.parse(file)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("audience")
            .hasMessageContaining("INTERNL");
    }
}
