package mobile.nimbus.assistant.policy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import mobile.nimbus.assistant.policy.Chunker.Chunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.ResponseStatus;

/** Puts the policy documents into the store, and finds the pieces that are closest to a question. */
@Service
public class PolicyIndex {

    private static final Logger log = LoggerFactory.getLogger(PolicyIndex.class);

    /**
     * One piece that a search found, with what its metadata says about it.
     *
     * @param id the piece's key in the store
     * @param score how close the piece is to the question: the cosine similarity of the two
     * embeddings. 1 is the same direction; unrelated texts are near 0
     */
    public record Hit(String id, double score, String document, String section, String title, String version,
            String audience, String text) {
    }

    /** What one run of the ingestion did. */
    public record Ingested(String run, int documents, int stored) {
    }

    /** A run was asked for while another one was still at work. The caller is told, with status 409. */
    @ResponseStatus(HttpStatus.CONFLICT)
    public static class IngestionRunning extends RuntimeException {

        IngestionRunning() {
            super("an ingestion is running; try again when it has finished");
        }
    }

    private final VectorStore store;

    /** True while a run is at work. */
    private final AtomicBoolean running = new AtomicBoolean();

    private final Path folder;

    private final double minScore;

    public PolicyIndex(VectorStore store, @Value("${nimbus.policies.dir}") String folder,
            @Value("${nimbus.policies.min-score}") double minScore) {
        this.store = store;
        this.folder = Path.of(folder);
        this.minScore = minScore;
    }

    /**
     * Reads every document, cuts it into pieces and stores the pieces. It can be run again at any
     * time: afterwards the store holds the documents as they are in the folder now, once.
     *
     * <p>Every piece carries the name of the run that stored it. The new pieces are stored first.
     * Only when that has worked are the pieces of every earlier run deleted. If the embedding
     * model fails half way, the old pieces are all still there and questions are still answered.
     * The price: between the two steps a search can find a piece twice, and if the deleting
     * fails, it stays that way until the next run that succeeds.
     *
     * <p>Only one run works at a time. Two runs at once would each delete the pieces of the
     * other, and the store would end up empty. The guard is in this process: with several
     * instances of the service, the lock has to be in the database, and that is not built.
     */
    public Ingested ingest() {
        if (!this.running.compareAndSet(false, true)) {
            throw new IngestionRunning();
        }
        try {
            return storeThenDelete();
        }
        finally {
            this.running.set(false);
        }
    }

    private Ingested storeThenDelete() {
        // Not a date on purpose: the store tries to read anything that looks like a date as one,
        // and then compares it as a date.
        String run = "run-" + System.currentTimeMillis();
        List<PolicyDocument> documents = PolicyDocument.readAll(this.folder);
        var pieces = new ArrayList<Document>();
        for (PolicyDocument document : documents) {
            for (Chunk chunk : Chunker.bySection(document)) {
                pieces.add(new Document(chunk.text(),
                        Map.of("document", document.id(), "section", chunk.section(), "title", document.title(),
                                "audience", document.audience(), "status", document.status(), "version", document.version(),
                                "effective", document.effective(), "run", run)));
            }
        }
        if (pieces.isEmpty()) {
            // A wrong folder must not look like "every document was removed".
            throw new IllegalStateException("no policy documents found in " + this.folder.toAbsolutePath()
                    + "; nothing was stored and nothing was deleted");
        }
        // Storing a piece means sending its text to the embedding model first: the part that costs money.
        this.store.add(pieces);
        this.store.delete(new FilterExpressionBuilder().ne("run", run).build());
        log.info("POLICY {} stored {} pieces from {} documents and deleted the pieces of earlier runs", run,
                pieces.size(), documents.size());
        return new Ingested(run, documents.size(), pieces.size());
    }

    /** The pieces whose meaning is closest to the question, closest first, as far as they reach the configured score. */
    public List<Hit> search(String question, int howMany) {
        return search(question, howMany, this.minScore);
    }

    /**
     * @param lowest a piece must have at least this score. A search by meaning always finds
     * something, however far away, so without a limit every question gets its full list
     */
    public List<Hit> search(String question, int howMany, double lowest) {
        var request = SearchRequest.builder().query(question).topK(howMany).similarityThreshold(lowest).build();
        return this.store.similaritySearch(request).stream().map(PolicyIndex::hit).toList();
    }

    private static Hit hit(Document piece) {
        return new Hit(piece.getId(), piece.getScore() == null ? 0 : piece.getScore(), about(piece, "document"),
                about(piece, "section"), about(piece, "title"), about(piece, "version"), about(piece, "audience"),
                piece.getText());
    }

    private static String about(Document piece, String name) {
        return String.valueOf(piece.getMetadata().get(name));
    }
}
