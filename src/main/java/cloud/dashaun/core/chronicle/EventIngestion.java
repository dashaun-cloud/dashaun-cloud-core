package cloud.dashaun.core.chronicle;

/** Records an event in the Chronicle. Other modules use this instead of the REST API. */
public interface EventIngestion {

    /**
     * Stores the event unless an event with the same id already exists.
     *
     * @return {@code true} if the event was stored, {@code false} if it was a duplicate
     */
    boolean ingest(ChronicleEvent event);
}
