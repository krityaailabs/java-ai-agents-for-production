import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;

/**
 * Section 22: what a container can reach. For each host:port it tries one TCP connection, with a
 * timeout of two seconds, and says what happened. It sends nothing over a connection it makes. A
 * name given without a port is only looked up: no connection is made to it.
 *
 * Run inside a container of docker/egress/compose.yml, as that file shows. On your own machine:
 *   java labs/s22/Probe.java localhost:8082 example.com
 */
public class Probe {

    public static void main(String[] targets) {
        for (String target : targets) {
            System.out.println(String.format("%-34s %s", target, probe(target)));
        }
    }

    static String probe(String target) {
        int colon = target.lastIndexOf(':');
        String host = colon < 0 ? target : target.substring(0, colon);
        InetAddress address;
        try {
            address = InetAddress.getByName(host);
        }
        catch (UnknownHostException noName) {
            return "no such name here";
        }
        if (colon < 0) {
            return "the name resolves to " + address.getHostAddress() + " (looked up only)";
        }
        int port = Integer.parseInt(target.substring(colon + 1));
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), 2000);
            return "reached (" + address.getHostAddress() + ")";
        }
        catch (java.net.SocketTimeoutException silent) {
            return "no answer in 2 s (" + address.getHostAddress() + ")";
        }
        catch (java.io.IOException refused) {
            return "not reached: " + refused.getMessage();
        }
    }

}
