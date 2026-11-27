package mobile.nimbus.assistant.team;

import java.util.List;

import mobile.nimbus.assistant.team.Specialists.HandBack;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What the service has before this section, as two designs: each of the two paths by itself.
 * "bills" is the loop of section 7 with the bill tools. "rules" is the answer from documents
 * of sections 8 and 9. Each is asked every question, also the ones it was not built for, so
 * that the comparison shows what each is good at and what it does with the rest.
 */
@Configuration
public class Apart {

    @Bean
    Design billsAlone(Specialists specialists) {
        return alone("bills", (customerId, question) -> specialists.bills(customerId, question));
    }

    @Bean
    Design rulesAlone(Specialists specialists) {
        return alone("rules", (customerId, question) -> specialists.rules(question));
    }

    private interface Asked {

        HandBack ask(int customerId, String question);

    }

    private static Design alone(String name, Asked specialist) {
        return new Design() {

            @Override
            public String name() {
                return name;
            }

            @Override
            public Reply answer(int customerId, String question) {
                HandBack back = specialist.ask(customerId, question);
                // PASSED_ON stands for every end that is not ANSWERED: a pass-on, a held-back answer, a budget used up.
                return new Reply(back.answer(), back.answered() ? "ANSWERED" : "PASSED_ON", List.of());
            }
        };
    }

}
