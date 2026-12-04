package ang3l.opus.decoder;

/**
 * Holds the JSON payload between launching the system "Save as" dialog and
 * receiving its result.
 *
 * <p>The document picker runs in another activity, so the caller can be
 * recreated (rotation, memory pressure) before the result arrives. A static
 * holder survives that recreation in the same process; if the process is
 * killed, {@link #take()} returns {@code null} and the caller reports a
 * cancelled export instead of crashing.
 */
final class PendingExport {
    private static String sJson;

    private PendingExport() {
    }

    static void set(String json) {
        sJson = json;
    }

    static boolean has() {
        return sJson != null;
    }

    static String take() {
        String json = sJson;
        sJson = null;
        return json;
    }

    static void clear() {
        sJson = null;
    }
}
