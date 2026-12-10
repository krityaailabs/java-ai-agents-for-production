import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.DeliverCallback;

/**
 * A stand-in for the service that texts a customer when a credit is written. It reads every
 * bill.credited message of the incident stack's broker, looks the credit up in billing, as the
 * real one does to write the text, and says what it found. It writes no text to anybody.
 *
 * Run it from the root of the repository, with the RabbitMQ client of your Maven repository:
 *   java -cp "$(ls ~/.m2/repository/com/rabbitmq/amqp-client/*\/amqp-client-*.jar | head -1)" labs/s25/Texts.java
 */
public class Texts {

    private static final Pattern MESSAGE = Pattern.compile("\"blId\":(\\d+),\"adjId\":(\\d+)");

    public static void main(String[] args) throws Exception {
        var factory = new ConnectionFactory();
        factory.setHost("localhost");
        factory.setPort(55672);
        factory.setUsername("nimbus");
        factory.setPassword("nimbus-local");
        var channel = factory.newConnection().createChannel();
        channel.exchangeDeclare("nimbus.billing", "topic", true);
        String queue = channel.queueDeclare("s25.texts", false, true, true, null).getQueue();
        channel.queueBind(queue, "nimbus.billing", "bill.credited");
        var http = HttpClient.newHttpClient();
        var found = new AtomicInteger();
        var missing = new AtomicInteger();
        System.out.println("TEXTS waiting for bill.credited on localhost:55672");
        DeliverCallback onMessage = (tag, delivery) -> {
            String body = new String(delivery.getBody(), StandardCharsets.UTF_8);
            Matcher m = MESSAGE.matcher(body);
            if (!m.find()) {
                System.out.println(LocalTime.now() + " TEXTS cannot read " + body);
                return;
            }
            try {
                String credits = http.send(HttpRequest.newBuilder(URI.create("http://localhost:8182/bills/" + m.group(1) + "/credits")).build(),
                        HttpResponse.BodyHandlers.ofString()).body();
                if (credits.contains("\"adjId\":" + m.group(2) + ",")) {
                    found.incrementAndGet();
                }
                else {
                    missing.incrementAndGet();
                    System.out.println(LocalTime.now() + " TEXTS credit " + m.group(2) + " of bill " + m.group(1)
                            + " not found in billing; no text sent");
                }
            }
            catch (Exception e) {
                System.out.println(LocalTime.now() + " TEXTS billing did not answer: " + e);
            }
            if ((found.get() + missing.get()) % 50 == 0) {
                System.out.println(LocalTime.now() + " TEXTS " + (found.get() + missing.get()) + " messages: " + found.get()
                        + " credits found, " + missing.get() + " not found");
            }
        };
        channel.basicConsume(queue, true, onMessage, tag -> {
        });
    }
}
