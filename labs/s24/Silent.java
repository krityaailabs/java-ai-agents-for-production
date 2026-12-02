import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * A model provider that takes every connection and never answers (section 24). The worst kind of
 * "down": nothing is refused, nothing fails, and a caller with no timeout waits.
 *
 *   java labs/s24/Silent.java 8093
 *
 * and start the assistant with --spring.ai.openai.base-url=http://localhost:8093/v1
 */
public class Silent {

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(args.length > 0 ? args[0] : "8093");
        List<Socket> held = new ArrayList<>();
        try (var server = new ServerSocket(port)) {
            System.out.println("Silent provider on port " + port + ": every connection is taken, and nothing is ever sent back");
            while (true) {
                Socket caller = server.accept();
                // Kept open, so that the caller's side does not see the connection close.
                held.add(caller);
                System.out.println(LocalTime.now().truncatedTo(ChronoUnit.MILLIS) + "  connection " + held.size() + " taken, not answered");
            }
        }
    }
}
