package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.beans.factory.ObjectProvider;

/** What the ingestion promises, checked with a store that we script: no model, no database. */
class IngestionTest {

    /** Counted from the folder, so that the test still holds when a document is added. */
    private static final List<PolicyDocument> DOCUMENTS = PolicyDocument.readAll(Path.of("../docs/policies"));

    private static final int PIECES = DOCUMENTS.stream().mapToInt(document -> Chunker.bySection(document).size()).sum();

    private final VectorStore store = mock(VectorStore.class);

    @SuppressWarnings("unchecked")
    private final PolicyIndex index = new PolicyIndex(this.store, mock(ObjectProvider.class), "../docs/policies", 0.25, 8, 60);

    @Test
    void theNewPiecesAreStoredBeforeTheOldOnesAreDeleted() {
        PolicyIndex.Ingested done = this.index.ingest();

        InOrder order = inOrder(this.store);
        order.verify(this.store).add(anyList());
        order.verify(this.store).delete(any(Filter.Expression.class));
        assertThat(done.documents()).isEqualTo(DOCUMENTS.size()).isGreaterThanOrEqualTo(10);
        assertThat(done.stored()).isEqualTo(PIECES).isGreaterThanOrEqualTo(55);
    }

    @Test
    void ifStoringFailsNothingIsDeletedAndTheNextRunCanStart() {
        doThrow(new IllegalStateException("the embedding model did not answer")).when(this.store).add(anyList());

        assertThatThrownBy(this.index::ingest).hasMessageContaining("embedding model");
        assertThatThrownBy(this.index::ingest).hasMessageContaining("embedding model");

        verify(this.store, times(2)).add(anyList());
        verify(this.store, never()).delete(any(Filter.Expression.class));
    }

    @Test
    void aFolderWithNoDocumentsDoesNotEmptyTheStore(@org.junit.jupiter.api.io.TempDir java.nio.file.Path empty) {
        @SuppressWarnings("unchecked")
        var lost = new PolicyIndex(this.store, mock(ObjectProvider.class), empty.toString(), 0.25, 8, 60);

        assertThatThrownBy(lost::ingest).hasMessageContaining("no policy documents found");

        verify(this.store, never()).add(anyList());
        verify(this.store, never()).delete(any(Filter.Expression.class));
    }

    @Test
    void aSecondRunIsRefusedWhileTheFirstIsStillAtWork() throws Exception {
        var storing = new CountDownLatch(1);
        var mayFinish = new CountDownLatch(1);
        doAnswer(call -> {
            storing.countDown();
            mayFinish.await(10, TimeUnit.SECONDS);
            return null;
        }).when(this.store).add(anyList());
        Thread first = new Thread(this.index::ingest);
        first.start();
        assertThat(storing.await(10, TimeUnit.SECONDS)).isTrue();

        // Without the guard, each of the two runs would delete the pieces of the other.
        assertThatThrownBy(this.index::ingest).isInstanceOf(PolicyIndex.IngestionRunning.class);

        mayFinish.countDown();
        first.join(10_000);
        verify(this.store, times(1)).delete(any(Filter.Expression.class));
        assertThat(this.index.ingest().stored()).isEqualTo(PIECES);
    }
}
