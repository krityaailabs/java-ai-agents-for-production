package mobile.nimbus.assistant.loop;

/**
 * The solution of lab s14, part 4: where the time of one run went. It listens to the events of
 * the run and looks at nothing else. Copy it to
 * nimbus-assistant/src/main/java/mobile/nimbus/assistant/loop/.
 */
public class Timing implements RunListener {

    private long modelMillis;

    private long toolMillis;

    private long total;

    /** When the last thing happened. A model call is known by its end only, so it began here. */
    private long last;

    /** When the first tool of the round that is running was announced, or -1 when no round is running. */
    private long roundStarted = -1;

    /** When the slowest tool of that round was done, as far as we have been told. */
    private long roundEnded;

    @Override
    public void on(RunEvent event) {
        switch (event) {
            case RunEvent.ToolStarted tool -> {
                if (this.roundStarted < 0) {
                    this.roundStarted = tool.atMillis();
                }
            }
            // Results arrive in the model's order. Each says when it was really there, so the latest one ends the round.
            case RunEvent.ToolFinished tool -> this.roundEnded = Math.max(this.roundEnded, tool.atMillis());
            case RunEvent.ModelCalled model -> {
                endOfRound();
                this.modelMillis += model.atMillis() - this.last;
            }
            case RunEvent.Stopped stopped -> {
                endOfRound();
                this.total = stopped.atMillis();
            }
            default -> {
                // The start of a run and a held-back answer take no time of their own.
            }
        }
        this.last = Math.max(this.last, event.atMillis());
    }

    /** Tools that ran at the same time are waited for once: from the first announcement to the last result. */
    private void endOfRound() {
        if (this.roundStarted >= 0) {
            this.toolMillis += this.roundEnded - this.roundStarted;
            this.roundStarted = -1;
            this.roundEnded = 0;
        }
    }

    public long modelMillis() {
        return this.modelMillis;
    }

    public long toolMillis() {
        return this.toolMillis;
    }

    public String summary() {
        return "TIMING %d ms: model %d ms, tools %d ms, the rest %d ms".formatted(this.total, this.modelMillis, this.toolMillis,
                this.total - this.modelMillis - this.toolMillis);
    }

}
