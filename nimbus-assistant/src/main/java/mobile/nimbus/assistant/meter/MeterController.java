package mobile.nimbus.assistant.meter;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import mobile.nimbus.assistant.replay.ReplayServer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a piece of work costs for each answer that is right, for the people who operate the
 * service. Like every path under /internal, it must be reachable from inside only.
 * <p>
 * One run asks the model hundreds of times. So it is a POST, never a link that a preview or a
 * crawler might follow; it runs only where the answers come from the replay server (replay, or
 * record, which is a decision to pay); and it has at most five takes. A run uses the replay
 * server's takes, which belong to the whole service, so one run at a time.
 */
@RestController
public class MeterController {

    private static final String TEXT = "text/plain;charset=UTF-8";

    private final AdviserCalls calls;

    private final PolicyCosts policy;

    static final int MOST_TAKES = 5;

    private final ReentrantLock busy = new ReentrantLock();

    private final boolean replayed;

    public MeterController(AdviserCalls calls, PolicyCosts policy, ObjectProvider<ReplayServer> replay) {
        this.calls = calls;
        this.policy = policy;
        this.replayed = replay.getIfAvailable() != null;
    }

    /** The advisers' calls of the traffic file, every question scored and priced. */
    @PostMapping(path = "/internal/meter/calls", produces = TEXT)
    public String calls(@RequestParam(defaultValue = "calls") String mode, @RequestParam(defaultValue = "1") int takes) {
        AdviserCalls.Mode chosen = Arrays.stream(AdviserCalls.Mode.values())
            .filter(one -> one.name().equalsIgnoreCase(mode))
            .findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "mode must be one of " + Arrays.toString(AdviserCalls.Mode.values()).toLowerCase(Locale.ROOT)));
        return alone(takes, () -> this.calls.table(this.calls.run(chosen, takes)));
    }

    /** The evaluation of section 9, priced: what one answer costs, and what one passing answer costs. */
    @PostMapping(path = "/internal/meter/policy", produces = TEXT)
    public String policy(@RequestParam(defaultValue = "v4") String prompt, @RequestParam(defaultValue = "3") int takes,
            @RequestParam(defaultValue = "false") boolean heldBack) {
        return alone(takes, () -> this.policy.table(this.policy.run(prompt, takes, heldBack)));
    }

    private String alone(int takes, Supplier<String> work) {
        if (!this.replayed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "a run asks the model hundreds of times: "
                    + "it runs with recordings only (the profiles replay or record)");
        }
        if (takes < 1 || takes > MOST_TAKES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "takes must be between 1 and " + MOST_TAKES);
        }
        if (!this.busy.tryLock()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "a run is going; ask again when it is done");
        }
        try {
            return work.get();
        }
        finally {
            this.busy.unlock();
        }
    }
}
