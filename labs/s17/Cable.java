import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * A cable between billing and the broker, for section 17: a plain TCP pass-through. Billing is
 * started so that it reaches the broker only through this program. Stop the program, and the
 * cable is cut: every connection through it drops, and no new one can be made. Start it again,
 * and the cable is back.
 *
 * usage: java labs/s17/Cable.java 5673 5672     (listens on 5673, passes everything on to the broker on 5672)
 */
public class Cable {

    public static void main(String[] args) throws IOException {
        int listen = args.length > 0 ? Integer.parseInt(args[0]) : 5673;
        int broker = args.length > 1 ? Integer.parseInt(args[1]) : 5672;
        try (ServerSocket server = new ServerSocket(listen)) {
            System.out.println("Cable on port " + listen + " to the broker on port " + broker);
            while (true) {
                Socket in = server.accept();
                Socket out = new Socket("localhost", broker);
                Thread.ofVirtual().start(() -> pipe(in, out));
                Thread.ofVirtual().start(() -> pipe(out, in));
            }
        }
    }

    private static void pipe(Socket from, Socket to) {
        try (InputStream read = from.getInputStream(); OutputStream write = to.getOutputStream()) {
            read.transferTo(write);
        }
        catch (IOException closed) {
            // One side has gone. The other is closed too, as a cut cable would.
        }
        finally {
            try {
                from.close();
                to.close();
            }
            catch (IOException ignored) {
            }
        }
    }

}
