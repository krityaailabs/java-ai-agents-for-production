package mobile.nimbus.network;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/**
 * The network operations feed, as the network team runs it: one event for every line that
 * loses or regains its tower, published to an exchange. It also answers questions about a tower.
 * It is a simulator. Nothing here measures a real network.
 */
@SpringBootApplication
public class NetworkApplication {

    public static final String EXCHANGE = "network.events";

    public static void main(String[] args) {
        SpringApplication.run(NetworkApplication.class, args);
    }

    @Bean
    TopicExchange networkEvents() {
        return new TopicExchange(EXCHANGE);
    }
}
