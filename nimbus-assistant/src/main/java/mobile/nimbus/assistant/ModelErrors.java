package mobile.nimbus.assistant;

import java.util.Map;

import com.openai.errors.OpenAIServiceException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** When the model call fails, say why in the response instead of a bare 500. */
@RestControllerAdvice
public class ModelErrors {

    @ExceptionHandler(OpenAIServiceException.class)
    public ResponseEntity<Map<String, Object>> modelCallFailed(OpenAIServiceException ex) {
        return ResponseEntity.status(502)
            .body(Map.of("error", "model_call_failed", "providerStatus", ex.statusCode(), "message",
                    String.valueOf(ex.getMessage())));
    }
}
