package mobile.nimbus.assistant.meter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** How the task of a streamed answer ends when the stream does not end well. */
class TaskOfAStreamTest {

    final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    final ObservationRegistry observations = ObservationRegistry.create();

    /** The server's end of one stream, after the filter has returned. */
    interface End {

        void of(AsyncListener listener, AsyncEvent event) throws Exception;
    }

    String outcome(End end) throws Exception {
        this.observations.observationConfig().observationHandler(new TaskMeter(this.meters));
        var filter = new TaskFilter(new Features(Map.of("selfservice", List.of("/selfservice/stream")), List.of("selfservice")),
                this.observations);
        var request = new MockHttpServletRequest("POST", "/selfservice/stream");
        request.setAsyncSupported(true);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (asked, answered) -> request.startAsync(asked, answered));
        assertThat(this.meters.find("nimbus.task.cost").summary()).as("the task is open while the stream is").isNull();

        var async = (MockAsyncContext) request.getAsyncContext();
        for (AsyncListener listener : async.getListeners()) {
            end.of(listener, new AsyncEvent(async));
        }
        var tasks = this.meters.find("nimbus.task.cost").summaries();
        assertThat(tasks).as("one request is one task").hasSize(1);
        var task = tasks.iterator().next();
        assertThat(task.count()).isEqualTo(1);
        return task.getId().getTag("outcome");
    }

    @Test
    void aStreamThatTimesOutIsATaskThatTimedOut() throws Exception {
        assertThat(outcome((listener, event) -> {
            listener.onTimeout(event);
            listener.onComplete(event);
        })).isEqualTo("timed_out");
    }

    @Test
    void aStreamWhoseReaderLeftIsAFailedTaskAndEndsOnce() throws Exception {
        assertThat(outcome((listener, event) -> {
            listener.onError(event);
            listener.onComplete(event);
        })).isEqualTo("failed");
    }
}
