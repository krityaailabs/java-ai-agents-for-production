package mobile.nimbus.assistant.meter;

import io.micrometer.observation.Observation;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.TracingObservationHandler;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

/**
 * An error goes into a span as its kind and the place it came from, never with its message. A
 * provider that refuses a request may repeat the request in its answer, the client puts that
 * answer into its exception, and a span would keep it: a customer's question, in the traces.
 * The message itself is in our log, where the rest of the customer's data is guarded too.
 */
@Component
class QuietErrors implements BeanPostProcessor {

    @Override
    @SuppressWarnings("unchecked")
    public Object postProcessAfterInitialization(Object bean, String name) {
        return bean instanceof TracingObservationHandler<?> handler
                ? new Quiet((TracingObservationHandler<Observation.Context>) handler) : bean;
    }

    /** The kind of an error, with the lines of code it passed through and no word of what it said. */
    static final class Kind extends RuntimeException {

        Kind(Throwable error) {
            super(error.getClass().getName(), null, false, true);
            setStackTrace(error.getStackTrace());
        }
    }

    private record Quiet(TracingObservationHandler<Observation.Context> handler) implements TracingObservationHandler<Observation.Context> {

        @Override
        public void onError(Observation.Context context) {
            if (context.getError() != null) {
                this.handler.getRequiredSpan(context).error(new Kind(context.getError()));
            }
        }

        @Override
        public void onStart(Observation.Context context) {
            this.handler.onStart(context);
        }

        @Override
        public void onStop(Observation.Context context) {
            this.handler.onStop(context);
        }

        @Override
        public void onEvent(Observation.Event event, Observation.Context context) {
            this.handler.onEvent(event, context);
        }

        @Override
        public void onScopeOpened(Observation.Context context) {
            this.handler.onScopeOpened(context);
        }

        @Override
        public void onScopeClosed(Observation.Context context) {
            this.handler.onScopeClosed(context);
        }

        @Override
        public void onScopeReset(Observation.Context context) {
            this.handler.onScopeReset(context);
        }

        @Override
        public boolean supportsContext(Observation.Context context) {
            return this.handler.supportsContext(context);
        }

        @Override
        public Tracer getTracer() {
            return this.handler.getTracer();
        }
    }
}
