package mobile.nimbus.assistant.meter;

import io.micrometer.common.KeyValues;
import org.springframework.ai.vectorstore.observation.DefaultVectorStoreObservationConvention;
import org.springframework.ai.vectorstore.observation.VectorStoreObservationContext;

/**
 * Spring AI's names for a search of a vector store, without the words that were searched for.
 * Spring AI 2.1.0 writes the text of every search into its observation, with no property to stop
 * it, and a span carries what the observation carries. Our searches are a customer's question.
 */
public class QuietSearches extends DefaultVectorStoreObservationConvention {

    @Override
    protected KeyValues queryContent(KeyValues keyValues, VectorStoreObservationContext context) {
        return keyValues;
    }
}
