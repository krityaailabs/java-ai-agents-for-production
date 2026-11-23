package mobile.nimbus.assistant.policy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import mobile.nimbus.assistant.policy.Chunker.Chunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Puts the policy documents into the store, and finds the pieces that are closest to a question. */
@Service
public class PolicyIndex {

    private static final Logger log = LoggerFactory.getLogger(PolicyIndex.class);

    /**
     * One piece that a search found.
     *
     * @param score how close the piece is to the question: the cosine similarity of the two
     * embeddings. 1 is the same direction; unrelated texts are near 0
     */
    public record Hit(double score, String document, String section, String text) {
    }

    private final VectorStore store;

    private final Path folder;

    public PolicyIndex(VectorStore store, @Value("${nimbus.policies.dir}") String folder) {
        this.store = store;
        this.folder = Path.of(folder);
    }

    /**
     * Reads every document, cuts it into pieces and stores the pieces. Storing a piece means
     * sending its text to the embedding model first: that is the part that costs money.
     *
     * @return how many pieces were stored
     */
    public int ingest() {
        var pieces = new ArrayList<Document>();
        for (PolicyDocument document : PolicyDocument.readAll(this.folder)) {
            for (Chunk chunk : Chunker.bySection(document)) {
                pieces.add(new Document(chunk.text(), Map.of("document", document.id(), "section", chunk.section())));
            }
        }
        this.store.add(pieces);
        log.info("POLICY stored {} pieces", pieces.size());
        return pieces.size();
    }

    /** The pieces whose meaning is closest to the question, closest first. */
    public List<Hit> search(String question, int howMany) {
        return this.store.similaritySearch(SearchRequest.builder().query(question).topK(howMany).build())
            .stream()
            .map(piece -> new Hit(piece.getScore() == null ? 0 : piece.getScore(),
                    String.valueOf(piece.getMetadata().get("document")), String.valueOf(piece.getMetadata().get("section")),
                    piece.getText()))
            .toList();
    }
}
