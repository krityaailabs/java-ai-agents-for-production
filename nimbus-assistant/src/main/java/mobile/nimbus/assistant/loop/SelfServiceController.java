package mobile.nimbus.assistant.loop;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Questions from customers in the self-service app. No adviser reads the answer first. In
 * this course the customer's number is a field of the request; in production it comes from
 * the app's signed-in session.
 */
@RestController
public class SelfServiceController {

    public record Question(int customerId, String question) {
    }

    private static final Logger log = LoggerFactory.getLogger(SelfServiceController.class);

    private final AgentLoop loop;

    private final Optional<ReplayServer> replay;

    private final Progress progress;

    private final ExecutorService runs = Executors.newVirtualThreadPerTaskExecutor();

    public SelfServiceController(AgentLoop loop, Optional<ReplayServer> replay, Progress progress) {
        this.progress = progress;
        this.loop = loop;
        this.replay = replay;
    }

    /** What the app shows. Nothing else about the run leaves the service on this path. */
    public record Answer(String answer) {
    }

    @PostMapping("/selfservice")
    public Answer ask(@RequestBody Question question) {
        return new Answer(this.loop.run(question.customerId(), question.question()).answer());
    }

    /**
     * The whole record of a run, for this course and for the people who operate the service.
     * It must not be reachable from the app: it shows what the app must never show.
     */
    @PostMapping("/internal/selfservice")
    public Run explain(@RequestBody Question question, @RequestParam(defaultValue = "1") int take) {
        // A model need not answer the same question the same way twice. With recordings, ?take=3 is its third answer.
        return this.replay.map(server -> server.withTake(take, false, () -> run(question))).orElseGet(() -> run(question));
    }

    /**
     * The same question, answered as a stream: a sentence when something is being looked up, and
     * the answer at the end. The app can show the sentences while the customer waits.
     */
    @PostMapping(path = "/selfservice/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter askAndWatch(@RequestBody Question question) {
        return stream(question, false);
    }

    /** Every event of a run as it happens, for the people who operate the service. Not for the app. */
    @PostMapping(path = "/internal/selfservice/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter explainAndWatch(@RequestBody Question question) {
        return stream(question, true);
    }

    private SseEmitter stream(Question question, boolean everything) {
        var emitter = new SseEmitter(60_000L);
        // The run gets a thread of its own. The thread that took the request goes back to the server at once.
        Future<?> running = this.runs.submit(() -> {
            try {
                this.loop.run(question.customerId(), question.question(), event -> send(emitter, event, everything));
                emitter.complete();
            }
            catch (RuntimeException broken) {
                emitter.completeWithError(broken);
            }
            catch (Error fatal) {
                // Nobody asks this thread how it ended. Without this line an error would end it and leave no trace.
                log.error("STREAM the run for customer {} died", question.customerId(), fatal);
                emitter.completeWithError(fatal);
                throw fatal;
            }
        });
        // When the reader is gone or the stream has been open too long, the run is told to stop.
        emitter.onError(gone -> running.cancel(true));
        emitter.onTimeout(() -> running.cancel(true));
        return emitter;
    }

    private void send(SseEmitter emitter, RunEvent event, boolean everything) {
        try {
            if (everything) {
                // One event, one line: the name of the event, and the event as JSON.
                emitter.send(SseEmitter.event().name(event.getClass().getSimpleName()).data(ModelWire.JSON.writeValueAsString(event)));
            }
            else {
                Optional<Progress.Line> line = this.progress.of(event);
                if (line.isPresent()) {
                    emitter.send(SseEmitter.event().name(line.get().name()).data(line.get().text()));
                }
            }
        }
        catch (IOException | IllegalStateException gone) {
            if (gone instanceof IllegalStateException failed && failed.getCause() != null) {
                // Not a reader who has gone: the event could not be written. That is a bug, and it is not hidden.
                throw failed;
            }
            // Nobody is reading. A thread is told to stop by interrupting it, and this is the run's thread.
            if (!Thread.currentThread().isInterrupted()) {
                log.info("STREAM the reader is gone, the run is cancelled: {}", gone.toString());
                Thread.currentThread().interrupt();
            }
        }
    }

    private Run run(Question question) {
        // With this class's log level at debug, the log has every event of a run at the moment it happens.
        return this.loop.run(question.customerId(), question.question(), event -> log.debug("EVENT {}", event));
    }
}
