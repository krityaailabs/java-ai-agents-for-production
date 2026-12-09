package mobile.nimbus.integration.window;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.listener.ChunkListener;
import org.springframework.batch.core.listener.StepExecutionListener;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.item.Chunk;

/**
 * What one window may spend. After a chunk, if the window has made as many model calls as it may,
 * the step is told to stop. It stops between chunks, never inside one, and the job ends STOPPED:
 * the next window with the same parameters goes on from the next letter. The limit is checked after
 * each chunk, so a window may spend up to one chunk less one call more than its limit; with a skip
 * that goes through a chunk again, up to two chunks less one call more. A window also stops when it
 * has run for longer than it may, at the end of the chunk in which that happened. It does not stop
 * when the export is read to its end: a stopped window with nothing left would only make the next
 * one start for nothing.
 */
public class ModelCallBudget implements ChunkListener<Object, Object>, StepExecutionListener {

    private static final Logger log = LoggerFactory.getLogger(ModelCallBudget.class);

    private final AtomicInteger calls;

    private final int perWindow;

    private final Duration maxTime;

    private final BacklogReader reader;

    private StepExecution step;

    private int atStart;

    private long startedMs;

    /** @param perWindow 0 for no limit; @param maxTime zero for no limit */
    public ModelCallBudget(AtomicInteger calls, int perWindow, Duration maxTime, BacklogReader reader) {
        this.calls = calls;
        this.perWindow = perWindow;
        this.maxTime = maxTime;
        this.reader = reader;
    }

    @Override
    public void beforeStep(StepExecution stepExecution) {
        this.step = stepExecution;
        this.atStart = this.calls.get();
        this.startedMs = System.currentTimeMillis();
    }

    @Override
    public void afterChunk(Chunk<Object> chunk) {
        if (this.step.isTerminateOnly() || this.reader.exhausted()) {
            return;
        }
        int spent = this.calls.get() - this.atStart;
        long ranMs = System.currentTimeMillis() - this.startedMs;
        if (this.perWindow > 0 && spent >= this.perWindow) {
            log.info("WINDOW {} model calls spent of {}: the window stops here", spent, this.perWindow);
            this.step.setTerminateOnly();
        }
        else if (!this.maxTime.isZero() && ranMs >= this.maxTime.toMillis()) {
            log.info("WINDOW ran {} s of {}: the window stops here", ranMs / 1000, this.maxTime.toSeconds());
            this.step.setTerminateOnly();
        }
    }
}
