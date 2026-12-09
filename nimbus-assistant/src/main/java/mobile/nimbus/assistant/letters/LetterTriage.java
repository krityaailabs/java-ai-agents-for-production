package mobile.nimbus.assistant.letters;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

/**
 * One model call for one letter: which team, which customer, which bill, and the question.
 * The provider holds the reply to the schema of {@link TriageReply}; {@link Triage#checked} holds
 * its numbers to the letter. One attempt at the model call may take {@code nimbus.letters.triage-timeout};
 * with the provider client's one retry, a triage ends inside the 30 seconds that its callers wait.
 */
@Service
public class LetterTriage {

    private static final Logger log = LoggerFactory.getLogger(LetterTriage.class);

    private final ChatClient chat;

    private final Duration timeout;

    public LetterTriage(ChatClient.Builder builder, @Value("${nimbus.letters.prompt:v1}") String version,
            @Value("${nimbus.letters.triage-timeout}") Duration timeout) {
        this.chat = builder.defaultSystem(instructions(version)).build();
        this.timeout = timeout;
    }

    public Triage triage(String letterId, String letter) {
        long started = System.nanoTime();
        TriageReply reply = this.chat.prompt().options(OpenAiResponsesChatOptions.builder().timeout(this.timeout)).user(letter).call()
            .entity(TriageReply.class, spec -> spec.useProviderStructuredOutput());
        if (reply == null || reply.team() == null) {
            throw new IllegalStateException("The model gave no team for letter " + letterId);
        }
        Triage triage = Triage.checked(letterId, letter, reply);
        log.info("TRIAGE {} -> {} customer={} bill={} in {} ms{}", letterId, triage.team(), triage.customerId(),
                triage.billId(), (System.nanoTime() - started) / 1_000_000,
                triage.dropped().isEmpty() ? "" : " dropped " + triage.dropped());
        return triage;
    }

    private static String instructions(String version) {
        try {
            return new ClassPathResource("prompts/letters-" + version + ".txt").getContentAsString(StandardCharsets.UTF_8);
        }
        catch (IOException ex) {
            throw new UncheckedIOException("No instructions prompts/letters-" + version + ".txt", ex);
        }
    }
}
