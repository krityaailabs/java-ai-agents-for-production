package mobile.nimbus.assistant.meter;

import java.io.IOException;
import java.util.Optional;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Opens a task for every request of a feature and closes it when the answer has gone out. A
 * streamed answer goes out after this filter has returned, so its task is closed when the
 * stream ends.
 * <p>
 * A stream whose reader leaves ends at once, and its task with it, while the run is told to stop.
 * A model call that is already on its way still comes back and is billed: it is counted on the
 * meters of the feature, and not in the cost of the task, which has ended. The task's cost is then
 * a little low, never high.
 */
public class TaskFilter extends OncePerRequestFilter {

    private static final Task.Convention CONVENTION = new Task.Convention();

    private final Features features;

    private final ObservationRegistry registry;

    public TaskFilter(Features features, ObservationRegistry registry) {
        this.features = features;
        this.registry = registry;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<String> feature = this.features.of(request.getRequestURI().substring(request.getContextPath().length()));
        if (feature.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        var task = new Task(feature.get(), this.features.oneRun(feature.get()));
        Observation observation = Observation.createNotStarted(CONVENTION, () -> task, this.registry).start();
        try (Observation.Scope scope = observation.openScope()) {
            chain.doFilter(request, response);
        }
        catch (IOException | ServletException | RuntimeException failed) {
            task.outcome("failed");
            observation.error(failed);
            observation.stop();
            throw failed;
        }
        if (request.isAsyncStarted()) {
            request.getAsyncContext().addListener(new AsyncListener() {

                @Override
                public void onComplete(AsyncEvent event) {
                    end(task, observation, response.getStatus());
                }

                @Override
                public void onTimeout(AsyncEvent event) {
                    task.outcome("timed_out");
                }

                @Override
                public void onError(AsyncEvent event) {
                    task.outcome("failed");
                }

                @Override
                public void onStartAsync(AsyncEvent event) {
                }
            });
        }
        else {
            end(task, observation, response.getStatus());
        }
    }

    private static void end(Task task, Observation observation, int status) {
        if (task.outcome().equals("unknown")) {
            // Nobody said more than the status. A refused request is not a failure of ours.
            task.outcome(status >= 500 ? "failed" : status >= 400 ? "refused" : "ok");
        }
        observation.stop();
    }
}
