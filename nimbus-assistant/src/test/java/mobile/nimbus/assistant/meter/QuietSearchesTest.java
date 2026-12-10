package mobile.nimbus.assistant.meter;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.common.KeyValue;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.observation.DefaultVectorStoreObservationConvention;
import org.springframework.ai.vectorstore.observation.VectorStoreObservationContext;

/** A search's span keeps what kind of search it was, and loses what was searched for. */
class QuietSearchesTest {

    static final String QUESTION = "How much is the late payment fee, and when is it charged?";

    static VectorStoreObservationContext search() {
        return VectorStoreObservationContext.builder("pg_vector", VectorStoreObservationContext.Operation.QUERY)
            .queryRequest(SearchRequest.builder().query(QUESTION).topK(4).build())
            .build();
    }

    static String values(Iterable<KeyValue> keyValues) {
        var text = new StringBuilder();
        keyValues.forEach(keyValue -> text.append(keyValue.getKey()).append('=').append(keyValue.getValue()).append('\n'));
        return text.toString();
    }

    @Test
    void springAisConventionWritesTheQuestionIntoTheSearch() {
        assertThat(values(new DefaultVectorStoreObservationConvention().getHighCardinalityKeyValues(search()))).contains(QUESTION);
    }

    @Test
    void oursKeepsTheKindOfSearchAndNotTheQuestion() {
        var quiet = new QuietSearches();

        assertThat(values(quiet.getHighCardinalityKeyValues(search()))).doesNotContain(QUESTION).contains("db.vector.query.top_k=4");
        assertThat(values(quiet.getLowCardinalityKeyValues(search()))).contains("db.operation.name=query");
    }
}
