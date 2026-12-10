package mobile.nimbus.billing;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Who may write a credit. Until section 22 anybody who could reach billing could, and every lock
 * of section 15 stood in front of the tools server only. Now a credit needs a token of our
 * authorization server that was issued for billing and holds the scope billing:credit. Only the
 * tools server's client is given that scope.
 *
 * The rule is written the closed way round: what is open is named, and everything else needs the
 * token. So an address that somebody adds later, as section 17 added the reversal of a credit, is
 * closed on the day it is written, without anybody remembering this class.
 *
 * Two things are named as open: reading, and paying a bill. That is a decision with a price,
 * written down in the threat register, not an oversight.
 */
@Configuration
// The rules are for requests over HTTP. A test of the outbox starts billing without a web server, and has none.
@ConditionalOnWebApplication
public class Security {

    @Bean
    SecurityFilterChain credits(HttpSecurity http) throws Exception {
        return http
            .authorizeHttpRequests(requests -> requests
                // Open, by name: every read, and a payment (register line T10).
                .requestMatchers(HttpMethod.GET, "/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/bills/*/payments").permitAll()
                // Everything else writes, or will: a credit, its reversal, and whatever comes next.
                .anyRequest().hasAuthority("SCOPE_billing:credit"))
            // Where a token is sent, it is checked on that request alone: nothing to remember, no cookie, no session.
            .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // The protection against forged requests from a browser works with a session. No browser logs in here.
            .csrf(csrf -> csrf.disable())
            .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
            .build();
    }

}
