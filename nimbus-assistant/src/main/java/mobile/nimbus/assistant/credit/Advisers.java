package mobile.nimbus.assistant.credit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Who may decide: an adviser who logged in at our authorization server. The request carries the
 * adviser's token, issued for this service, with the scope for deciding. That holds for a credit, where
 * the name written down is the token's subject, and for the adviser's yes to a tool call of section 4,
 * which can record a payment.
 */
@Configuration
public class Advisers {

    @Bean
    SecurityFilterChain whoMayDecide(HttpSecurity http, @Value("${nimbus.credits.decide-scope}") String scope,
            @Value("${nimbus.guard.switches.press-scope}") String press) throws Exception {
        return http
            .authorizeHttpRequests(requests -> requests
                .requestMatchers(HttpMethod.POST, "/internal/credits/*/decision").hasAuthority("SCOPE_" + scope)
                // The yes of section 4 carries out a tool call that cannot be undone, such as a payment.
                .requestMatchers(HttpMethod.POST, "/assist/decisions/*").hasAuthority("SCOPE_" + scope)
                // Section 17: taking a written credit back is a decision too.
                .requestMatchers(HttpMethod.POST, "/internal/credits/*/reversal").hasAuthority("SCOPE_" + scope)
                // Section 21: the questions that were passed on to an adviser hold what customers wrote, and closing one is
                // an adviser's act: the list and the closing both need the adviser's token.
                .requestMatchers("/internal/handovers", "/internal/handovers/**").hasAuthority("SCOPE_" + scope)
                // Section 21: a kill switch is pressed by a person who logged in, in either direction: switching the agent
                // back on is the press that an attacker would want. The name kept with the press is the token's.
                .requestMatchers(HttpMethod.POST, "/internal/switches/*").hasAuthority("SCOPE_" + press)
                // Every other address of this service is as open as it was before, to a caller that sends no token: reading the list,
                // settling, the customers' requests. A team that ships this closes the /internal ones too.
                .anyRequest().permitAll())
            // A token is checked on every request that carries one: nothing to remember, and no cookie.
            .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // A browser never sends a bearer token by itself, so a request forged on another page carries none.
            .csrf(csrf -> csrf.disable())
            .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
            .build();
    }

}
