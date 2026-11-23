package mobile.nimbus.assistant.policy;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Where the pieces of the policy documents are kept, each with its embedding. The service
 * keeps them in PostgreSQL, in a table that the pgvector extension can search by meaning.
 */
@Configuration
public class PolicyStoreConfig {

    /** The embedding model we use returns vectors of this length. The table's column is declared with it. */
    static final int DIMENSIONS = 1536;

    static final String TABLE = "policy_chunk";

    @Bean
    @ConditionalOnProperty(name = "nimbus.policies.store", havingValue = "pgvector", matchIfMissing = true)
    VectorStore policyStore(JdbcTemplate jdbc, EmbeddingModel embeddings) {
        return PgVectorStore.builder(jdbc, embeddings)
            .vectorTableName(TABLE)
            // Said here, so that the store does not embed a test sentence at every start to find out.
            .dimensions(DIMENSIONS)
            // Creates the extension, the table and its index if they are not there.
            .initializeSchema(true)
            .build();
    }

    /** For tests that should need no database: the same interface, kept in memory. */
    @Bean
    @ConditionalOnProperty(name = "nimbus.policies.store", havingValue = "memory")
    VectorStore policyStoreInMemory(EmbeddingModel embeddings) {
        return SimpleVectorStore.builder(embeddings).build();
    }
}
