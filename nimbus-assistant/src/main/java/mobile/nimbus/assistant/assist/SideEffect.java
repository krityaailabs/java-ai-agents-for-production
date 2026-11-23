package mobile.nimbus.assistant.assist;

/** What a tool does to the world when the model calls it. Every tool must say. */
public enum SideEffect {

    /** Looks something up. Calling it twice, or by mistake, changes nothing. */
    READS_ONLY,

    /** Changes something that a person can put back. No tool is in this class yet; one that is must log who asked. */
    CAN_BE_UNDONE,

    /** Changes something that cannot be put back from here: money, messages to customers, orders. */
    CANNOT_BE_UNDONE

}
