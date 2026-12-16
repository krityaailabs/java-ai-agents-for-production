package mobile.nimbus.assistant.meter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import mobile.nimbus.assistant.policy.PolicyAnswers.Answer;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.Reader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Answers from our rules, kept for a while, so that the same question is not paid for twice.
 * <p>
 * The key holds everything the answer was made from: who asks, how it is asked (the text of the
 * instructions, the model, the route), the question, and every piece of the documents that the
 * search found, with its title, audience, version and text. A document that changes gives different pieces, so a new answer. What the key does not hold
 * cannot change the answer: that is the rule a cache of answers lives by.
 * <p>
 * Only the answers from our rules are kept. An answer about a customer's bills is about that
 * customer and that moment, and is never kept.
 */
@Component
public class AnswerCache {

    private final Cache<String, Answer> answers;

    /** Answers that a request is getting from the model right now. A second request for one waits for it. */
    private final ConcurrentHashMap<String, CompletableFuture<Answer>> coming = new ConcurrentHashMap<>();

    private final boolean enabled;

    /** How long a request waits for the same answer that another request is getting. Then it asks itself. */
    private final Duration waitFor;

    /** Requests waiting right now for an answer that another request is getting. */
    private final AtomicInteger waiting = new AtomicInteger();

    private final Counter hits;

    private final Counter misses;

    public AnswerCache(MeterRegistry meters, @Value("${nimbus.policies.cache.enabled:false}") boolean enabled,
            @Value("${nimbus.policies.cache.size:1000}") long size,
            @Value("${nimbus.policies.cache.keep-for:24h}") Duration keepFor,
            @Value("${nimbus.policies.cache.wait-for:30s}") Duration waitFor) {
        this.enabled = enabled;
        this.waitFor = waitFor;
        this.answers = Caffeine.newBuilder().maximumSize(size).expireAfterWrite(keepFor).build();
        this.hits = counter(meters, "hit");
        this.misses = counter(meters, "miss");
        Gauge.builder("nimbus.answers.cached", this.answers, Cache::estimatedSize)
            .description("Answers from our rules that are kept now")
            .register(meters);
    }

    private static Counter counter(MeterRegistry meters, String result) {
        return Counter.builder("nimbus.answers.cache")
            .description("Questions to our rules: answered from the cache (hit) or by the model (miss)")
            .tag("result", result)
            .register(meters);
    }

    /**
     * The kept answer for this question, or a new one, which is kept. An answer that failed is
     * not kept: the supplier throws, and nothing is stored. Nor is an answer that found nothing: it
     * may be one unlucky reply of the model, or no reply at all, and it would be served for a day.
     */
    public Answer answer(String question, Reader reader, String howAsked, List<Hit> pieces, Supplier<Answer> fresh) {
        if (!this.enabled) {
            return fresh.get();
        }
        String key = key(question, reader, howAsked, pieces);
        Answer kept = this.answers.getIfPresent(key);
        if (kept != null) {
            this.hits.increment();
            return kept;
        }
        var mine = new CompletableFuture<Answer>();
        CompletableFuture<Answer> other = this.coming.putIfAbsent(key, mine);
        if (other != null) {
            // Another request is getting this answer right now: its answer is this one's too, if it comes in time.
            Answer theirs = waitFor(other);
            if (theirs != null) {
                this.hits.increment();
                return theirs;
            }
            this.misses.increment();
            return fresh.get();
        }
        try {
            kept = this.answers.getIfPresent(key);
            if (kept != null) {
                // Kept by a request that finished between our two looks.
                this.hits.increment();
                mine.complete(kept);
                return kept;
            }
            this.misses.increment();
            // Made on this thread, so that its model call counts for this request, and with no lock held.
            Answer answer = fresh.get();
            if (answer.found()) {
                this.answers.put(key, answer);
            }
            mine.complete(answer);
            return answer;
        }
        catch (RuntimeException | Error failed) {
            if (stoppedHere(failed)) {
                // This request was stopped, the model was not at fault: whoever waits asks for itself.
                mine.complete(null);
            }
            else {
                // Whoever waits for this answer gets the failure too. Nothing is kept: the next request asks the model again.
                mine.completeExceptionally(failed);
            }
            throw failed;
        }
        finally {
            this.coming.remove(key, mine);
        }
    }

    /** Whether the request of this thread was itself cancelled or interrupted, so that the failure is its own. */
    private static boolean stoppedHere(Throwable failed) {
        for (Throwable at = failed; at != null; at = at.getCause()) {
            if (at instanceof InterruptedException || at instanceof CancellationException) {
                return true;
            }
        }
        return Thread.currentThread().isInterrupted();
    }

    /**
     * The other request's answer, or null when it did not come in time, or when that request was stopped. Its failure is thrown as it
     * was thrown there.
     */
    private Answer waitFor(CompletableFuture<Answer> other) {
        this.waiting.incrementAndGet();
        try {
            return other.get(this.waitFor.toMillis(), TimeUnit.MILLISECONDS);
        }
        catch (TimeoutException late) {
            return null;
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for an answer", interrupted);
        }
        catch (ExecutionException failed) {
            if (failed.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(failed.getCause());
        }
        finally {
            this.waiting.decrementAndGet();
        }
    }

    int waiting() {
        return this.waiting.get();
    }

    static String key(String question, Reader reader, String howAsked, List<Hit> pieces) {
        var key = new StringBuilder();
        part(key, String.valueOf(reader));
        part(key, howAsked);
        part(key, normal(question));
        for (Hit piece : pieces) {
            for (String part : new String[] { piece.document(), piece.section(), piece.title(), piece.audience(), piece.version(),
                    piece.text() }) {
                part(key, part);
            }
        }
        return sha256(key.toString());
    }

    /** Each part with its length before it: a piece's text may hold any separator we could choose. */
    private static void part(StringBuilder key, String part) {
        String text = String.valueOf(part);
        key.append(text.length()).append(':').append(text);
    }

    /** The same question typed a little differently: case, spaces, the question mark. Not a different wording. */
    static String normal(String question) {
        return question.toLowerCase(Locale.ROOT).strip().replaceAll("\\s+", " ").replaceAll("[?.!]+$", "");
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public long size() {
        return this.answers.estimatedSize();
    }
}
