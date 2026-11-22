package mobile.nimbus.billing;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class BillingApplication {

    public static final String EXCHANGE = "nimbus.billing";

    public static void main(String[] args) {
        SpringApplication.run(BillingApplication.class, args);
    }

    @Bean
    TopicExchange billingExchange() {
        return new TopicExchange(EXCHANGE);
    }
}
