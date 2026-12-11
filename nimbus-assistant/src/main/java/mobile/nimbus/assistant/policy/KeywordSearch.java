package mobile.nimbus.assistant.policy;

import java.util.List;

import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Finds pieces by the words they contain. The framework's stores search by meaning only, so
 * this part is ours: one SQL statement against the same table.
 */
public interface KeywordSearch {

    /** The pieces that contain words of the question, the best match first. None if no word is found. */
    List<Hit> search(String question, int howMany, Reader reader);

    /** PostgreSQL's own full-text search. */
    @Component
    @ConditionalOnProperty(name = "nimbus.policies.store", havingValue = "pgvector", matchIfMissing = true)
    class InPostgres implements KeywordSearch {

        /*
         * plainto_tsquery turns the question into words: it drops words such as "what" and "is",
         * and cuts endings, so that "includes" and "include" are the same word. It joins the words
         * with AND. A question is not a list of words that must all be there, so the ANDs are
         * replaced by ORs: a piece is found if it has any of the words. The second parse is done
         * with 'simple', which leaves the words as they are: they have been cut once, and cutting
         * a cut word again changes some of them ("guarantee" would no longer find "guarantee").
         * ts_rank_cd then puts first the pieces in which the words occur more often. It does not
         * allow for the length of a piece, and it does not know that a word is rare.
         * Many pieces get the same rank. Among those the order is by document and section, so that
         * the same question gives the same list every time and after every ingestion.
         */
        private static final String SQL = """
                select id::text, content, metadata ->> 'document' as document, metadata ->> 'section' as section,
                       metadata ->> 'title' as title, metadata ->> 'version' as version,
                       metadata ->> 'audience' as audience,
                       ts_rank_cd(to_tsvector('english', content), words) as score
                  from %s,
                       to_tsquery('simple', replace(plainto_tsquery('english', ?)::text, '&', '|')) as words
                 where to_tsvector('english', content) @@ words
                   and metadata ->> 'audience' = any (string_to_array(?, ','))
                   and metadata ->> 'status' = 'CURRENT'
                 order by score desc, document, section
                 limit ?
                """.formatted(PolicyStoreConfig.TABLE);

        private final JdbcTemplate jdbc;

        InPostgres(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public List<Hit> search(String question, int howMany, Reader reader) {
            return this.jdbc.query(SQL,
                    (row, n) -> new Hit(row.getString("id"), row.getDouble("score"), row.getString("document"),
                            row.getString("section"), row.getString("title"), row.getString("version"),
                            row.getString("audience"), row.getString("content")),
                    question, String.join(",", reader.mayRead()), howMany);
        }
    }
}
