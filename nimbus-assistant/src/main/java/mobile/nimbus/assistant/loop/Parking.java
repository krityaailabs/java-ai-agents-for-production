package mobile.nimbus.assistant.loop;

/**
 * Where a run waits for a person. The loop knows nothing about people, queues or screens: when a
 * proposal has passed its check, it hands the run over here and stops working on it.
 */
@FunctionalInterface
public interface Parking {

    /**
     * Takes a run that has to wait.
     *
     * @return what the customer is told meanwhile
     */
    String park(Parked parked);

}
