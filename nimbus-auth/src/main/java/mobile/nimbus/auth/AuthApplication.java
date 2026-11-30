package mobile.nimbus.auth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The authorization server of this course: it knows the hosts, and gives each a token that says
 * which host it is, for which server the token is meant, and what the host may do there. From
 * section 15 it also knows the advisers, who log in for the advisers' screen (see Logins).
 */
@SpringBootApplication
public class AuthApplication {

    public static void main(String[] args) {
        SpringApplication.run(AuthApplication.class, args);
    }

}
