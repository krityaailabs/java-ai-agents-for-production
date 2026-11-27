package mobile.nimbus.assistant.loop;

/**
 * Somebody who wants to know what a run is doing while it is doing it. Events arrive one at a
 * time and on the thread of the run, also when tools ran at the same time on threads of their
 * own. So a listener needs no lock. It also means that a slow listener makes the run slow.
 */
@FunctionalInterface
public interface RunListener {

    void on(RunEvent event);

}
