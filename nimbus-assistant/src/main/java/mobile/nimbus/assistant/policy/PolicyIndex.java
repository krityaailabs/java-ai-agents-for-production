package mobile.nimbus.assistant.policy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import mobile.nimbus.assistant.policy.Chunker.Chunk;
import mobile.nimbus.assistant.release.Provider;
import mobile.nimbus.assistant.release.ProviderSkipped;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.ResponseStatus;

/** Puts the policy documents into the store, and finds the pieces that fit a question. */
@Service
public class PolicyIndex {

    private static final Logger log = LoggerFactory.getLogger(PolicyIndex.class);

    /**
     * One piece that a search found.
     *
     * @param id the piece's key in the store
     * @param score how well the piece fits the question; higher is better. What the number means
     * depends on the kind of search, so scores of different kinds must not be compared
     */
    public record Hit(String id, double score, String document, String section, String title, String version,
            String audience, String text) {

        Hit withScore(double newScore) {
            return new Hit(this.id, newScore, this.document, this.section, this.title, this.version, this.audience,
                    this.text);
        }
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

    /** The kinds of search. */
    public enum How {

        /** By meaning: the pieces whose embedding is closest to the embedding of the question. */
        VECTOR,
        /** By words: the pieces that contain words of the question. */
        KEYWORD,
        /** Both, with the two lists merged by rank. */
        HYBRID

    }

    private final VectorStore store;

    /** True while a run is at work. */
    private final AtomicBoolean running = new AtomicBoolean();

    private final ObjectProvider<KeywordSearch> keywords;

    private final Path folder;

    private final double minScore;

    private final int candidates;

    private final int rankConstant;

    public PolicyIndex(VectorStore store, ObjectProvider<KeywordSearch> keywords,
            @Value("${nimbus.policies.dir}") String folder, @Value("${nimbus.policies.min-score}") double minScore,
            @Value("${nimbus.policies.candidates}") int candidates,
            @Value("${nimbus.policies.rank-constant}") int rankConstant) {
        this.rankConstant = rankConstant;
        this.store = store;
        this.keywords = keywords;
        this.folder = Path.of(folder);
        this.minScore = minScore;
        this.candidates = candidates;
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
     * other, and the store would end up empty. There are two guards: one in this process, and, for the
     * other instances of the service, an advisory lock in the database. The database lets go of that
     * lock when its connection ends, so a process that dies half way does not keep it.
     */
    public Ingested ingest() {
        if (!this.running.compareAndSet(false, true)) {
            throw new IngestionRunning();
        }
        try {
            return this.database == null ? storeThenDelete() : aloneInTheDatabase();
        }
        finally {
            this.running.set(false);
        }
    }

    /** The number of our lock among the database's advisory locks: any number that nobody else here uses. */
    static final long INGESTION_LOCK = 24_016;

    private DataSource database;

    @Autowired(required = false)
    void setDatabase(DataSource database, @Value("${nimbus.policies.store:pgvector}") String kindOfStore) {
        // Pieces kept in memory belong to this process alone: no other instance can delete them, and the
        // database beside them need not be PostgreSQL.
        this.database = "pgvector".equals(kindOfStore) ? database : null;
    }

    private Ingested aloneInTheDatabase() {
        // The lock belongs to this one connection, so the connection is held until the run is over.
        try (Connection connection = this.database.getConnection(); Statement statement = connection.createStatement()) {
            if (!answer(statement, "select pg_try_advisory_lock(" + INGESTION_LOCK + ")")) {
                throw new IngestionRunning();
            }
            try {
                return storeThenDelete();
            }
            finally {
                answer(statement, "select pg_advisory_unlock(" + INGESTION_LOCK + ")");
            }
        }
        catch (SQLException failed) {
            throw new IllegalStateException("the ingestion's lock in the database could not be used", failed);
        }
    }

    private static boolean answer(Statement statement, String sql) throws SQLException {
        try (ResultSet row = statement.executeQuery(sql)) {
            return row.next() && row.getBoolean(1);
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

    /** The pieces that fit the question best, best first. A piece found by meaning must reach the configured score. */
    public List<Hit> search(String question, int howMany, How how, Reader reader) {
        return search(question, howMany, how, reader, this.minScore);
    }

    /**
     * @param lowest a piece found by meaning must have at least this score. A search by meaning
     * always finds something, however far away. A search by words finds nothing if no word fits,
     * so it needs no such limit
     */
    public List<Hit> search(String question, int howMany, How how, Reader reader, double lowest) {
        return switch (how) {
            case VECTOR -> byMeaning(question, howMany, reader, lowest);
            case KEYWORD -> byWords(question, howMany, reader);
            // Each list is much longer than what is asked for. A piece that is first by words and
            // twelfth by meaning has to be in both lists to get the points of both.
            case HYBRID -> {
                List<Hit> meaning = byMeaningWhileTheProviderAnswers(question, Math.max(howMany, this.candidates), reader, lowest);
                List<Hit> hits = Fusion.reciprocalRank(
                        List.of(meaning, byWords(question, Math.max(howMany, this.candidates), reader)),
                        howMany, this.rankConstant);
                // From section 24: half a search that finds nothing has not shown that our documents
                // hold nothing. The person is told that we cannot answer now, not that we have no rule.
                if (meaning == NOT_SEARCHED && hits.isEmpty()) {
                    throw new ProviderSkipped(this.provider.remaining());
                }
                yield hits;
            }
        };
    }

    /** From section 24: the answer of a search by meaning that was not made, because the provider is down. */
    private static final List<Hit> NOT_SEARCHED = java.util.Collections.unmodifiableList(new java.util.ArrayList<>());

    /** From section 24: what this service knows about the provider, which also makes the embeddings. */
    private Provider provider;

    @Autowired(required = false)
    void setProvider(Provider provider) {
        this.provider = provider;
    }

    /**
     * The search by meaning needs the provider: the question has to be embedded by the same model
     * that embedded the pieces, and no other model's vectors can be compared with them. When the
     * provider is down, a hybrid search goes on with the search by words alone.
     */
    private List<Hit> byMeaningWhileTheProviderAnswers(String question, int howMany, Reader reader, double lowest) {
        if (this.provider == null) {
            return byMeaning(question, howMany, reader, lowest);
        }
        if (this.provider.skipped()) {
            log.info("POLICY the provider failed a moment ago; searching by words only");
            return NOT_SEARCHED;
        }
        try {
            return byMeaning(question, howMany, reader, lowest);
        }
        catch (RuntimeException ex) {
            if (!Provider.trouble(ex)) {
                throw ex;
            }
            this.provider.failed();
            log.warn("POLICY the question could not be embedded ({}); searching by words only", Provider.firstLine(ex));
            return NOT_SEARCHED;
        }
    }

    /*
     * What the reader may see is part of the search itself, in both kinds of search. Filtering the
     * list afterwards would be simpler and wrong twice: a forbidden piece would take the place of
     * an allowed one, and one forgotten filter in one new method would show everything.
     */
    private List<Hit> byMeaning(String question, int howMany, Reader reader, double lowest) {
        var filter = new FilterExpressionBuilder();
        var request = SearchRequest.builder()
            .query(question)
            .topK(howMany)
            .similarityThreshold(lowest)
            // A withdrawn document stays in the store, so that we can see what it said. No search returns it.
            .filterExpression(
                    filter.and(filter.in("audience", reader.mayRead().toArray()), filter.eq("status", "CURRENT")).build())
            .build();
        return this.store.similaritySearch(request).stream().map(PolicyIndex::hit).toList();
    }

    private List<Hit> byWords(String question, int howMany, Reader reader) {
        KeywordSearch search = this.keywords.getIfAvailable();
        if (search == null) {
            throw new IllegalStateException("the search by words needs the PostgreSQL store (nimbus.policies.store=pgvector)");
        }
        return search.search(question, howMany, reader);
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
