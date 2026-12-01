package mobile.nimbus.billing;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
public class BillingApplication {

    public static final String EXCHANGE = "nimbus.billing";

    public static void main(String[] args) {
        SpringApplication.run(BillingApplication.class, args);
    }

    @Bean
    TopicExchange billingExchange() {
        return new TopicExchange(EXCHANGE);
    }

    /** Section 17: how the outbox relay reaches the broker. A test puts a sender of its own in its place. */
    @Bean
    OutboxRelay.Sender toTheBroker(RabbitTemplate rabbit, @Value("${nimbus.billing.outbox.confirm-within}") java.time.Duration within) {
        return OutboxRelay.toTheBroker(rabbit, within.toMillis());
    }
}
