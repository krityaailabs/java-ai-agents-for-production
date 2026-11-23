package mobile.nimbus.assistant.experiments;

import com.knuddels.jtokkit.api.EncodingType;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.stereotype.Component;

/**
 * Counts tokens on this machine, without calling anyone. The count is an estimate: only the
 * provider knows what it will bill.
 */
@Component
public class TokenCounter {

    private final TokenCountEstimator estimator = new JTokkitTokenCountEstimator(EncodingType.O200K_BASE);

    public int count(String text) {
        return this.estimator.estimate(text);
    }
}
