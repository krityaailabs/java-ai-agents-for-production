package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import mobile.nimbus.assistant.policy.Chunker.Chunk;
import org.junit.jupiter.api.Test;

class ChunkerTest {

    private static final String FILE = """
            ---
            id: late-payment
            title: Late payment
            audience: PUBLIC
            version: 2026-01
            effective: 2026-01-01
            status: CURRENT
            ---
            # Late payment

            A bill is due on the date printed on it.

            ## Late payment fee

            If a bill is still unpaid 15 days after its due date, a late payment fee of ₹100 is added to the next bill.

            ## Waiving the fee

            A customer who has paid every bill on time for the previous 12 months can ask for the fee to be waived.
            """;

    @Test
    void theLinesAtTheTopDescribeTheDocument() {
        PolicyDocument document = PolicyDocument.parse(FILE);

        assertThat(document.id()).isEqualTo("late-payment");
        assertThat(document.audience()).isEqualTo("PUBLIC");
        assertThat(document.status()).isEqualTo("CURRENT");
        assertThat(document.body()).startsWith("# Late payment").doesNotContain("audience:");
    }

    @Test
    void aDocumentThatDoesNotSayWhoMayReadItIsRejected() {
        assertThatThrownBy(() -> PolicyDocument.parse(FILE.replace("audience: PUBLIC\n", "")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("audience");
    }

    @Test
    void aMisspelledStatusIsRejectedAndDoesNotQuietlyDecideWhetherTheDocumentApplies() {
        assertThatThrownBy(() -> PolicyDocument.parse(FILE.replace("status: CURRENT", "status: CURENT")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("CURENT");
    }

    @Test
    void aFileThatIsNotLaidOutAsADocumentSaysWhatIsWrongWithIt() {
        assertThatThrownBy(() -> PolicyDocument.parse("# Late payment\n\nA bill is due."))
            .hasMessageContaining("must start with a line of three dashes");
        assertThatThrownBy(() -> PolicyDocument.parse("---\nid: late-payment\n# Late payment\n"))
            .hasMessageContaining("must end with a line of three dashes");
        assertThatThrownBy(() -> PolicyDocument.parse(FILE.replace("audience: PUBLIC", "audience PUBLIC")))
            .hasMessageContaining("name: value");
    }

    @Test
    void cutBySectionEveryPieceSaysWhatItIsAbout() {
        List<Chunk> chunks = Chunker.bySection(PolicyDocument.parse(FILE));

        assertThat(chunks).extracting(Chunk::section)
            .containsExactly("Introduction", "Late payment fee", "Waiving the fee");
        assertThat(chunks.get(1).text()).startsWith("Late payment: Late payment fee").contains("₹100");
        assertThat(chunks.get(2).text()).startsWith("Late payment: Waiving the fee").doesNotContain("₹100");
    }

    @Test
    void cutBySizeAHeadingCanEndUpAwayFromItsText() {
        List<Chunk> chunks = Chunker.bySize(PolicyDocument.parse(FILE), 30);

        // The splitter counts tokens and knows nothing of headings: some piece ends with one.
        assertThat(chunks).anyMatch(chunk -> chunk.text().lines().reduce((first, last) -> last).orElse("").startsWith("#"));
    }
}
