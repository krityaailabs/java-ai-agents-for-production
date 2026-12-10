package mobile.nimbus.assistant.meter;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import org.springframework.stereotype.Component;

/**
 * Takes the full address out of every observation of an HTTP request, the ones we receive and the
 * ones we make. Spring writes it as http.url, and some of our addresses have the customer's number
 * in them: /customers/1042/bills. The pattern of the path stays, in the key uri, and that is what a
 * trace needs: which kind of request, not whose.
 */
@Component
public class QuietAddresses implements ObservationFilter {

    static final String ADDRESS = "http.url";

    @Override
    public Observation.Context map(Observation.Context context) {
        context.removeHighCardinalityKeyValue(ADDRESS);
        return context;
    }
}
