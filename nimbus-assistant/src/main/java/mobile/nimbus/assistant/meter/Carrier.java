package mobile.nimbus.assistant.meter;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;

/**
 * Something that model calls are counted into while it is open: a task, or a tab that a report
 * opens around part of a task. A model call is counted into every carrier above it.
 */
public interface Carrier {

    void add(Spend spend);

    /** A running total. Model calls of one task can end on several threads at once. */
    final class Sum {

        private final AtomicReference<BigDecimal> dollars = new AtomicReference<>(BigDecimal.ZERO);

        private final LongAdder calls = new LongAdder();

        private final LongAdder unpriced = new LongAdder();

        private final LongAdder input = new LongAdder();

        private final LongAdder output = new LongAdder();

        private final LongAdder cached = new LongAdder();

        private final LongAdder reasoning = new LongAdder();

        void add(Spend spend) {
            this.calls.increment();
            this.input.add(spend.use().input());
            this.output.add(spend.use().output());
            this.cached.add(spend.use().cached());
            this.reasoning.add(spend.use().reasoning());
            if (spend.priced()) {
                this.dollars.accumulateAndGet(spend.dollars(), BigDecimal::add);
            }
            else {
                this.unpriced.increment();
            }
        }

        public BigDecimal dollars() {
            return this.dollars.get();
        }

        public long calls() {
            return this.calls.sum();
        }

        /** Calls whose cost is not in {@link #dollars()}, because the price list had no price for them. */
        public long unpriced() {
            return this.unpriced.sum();
        }

        public long inputTokens() {
            return this.input.sum();
        }

        public long outputTokens() {
            return this.output.sum();
        }

        /** The part of {@link #inputTokens()} that was read from the provider's cache. */
        public long cachedTokens() {
            return this.cached.sum();
        }

        /** The part of {@link #outputTokens()} that was reasoning. */
        public long reasoningTokens() {
            return this.reasoning.sum();
        }
    }
}
