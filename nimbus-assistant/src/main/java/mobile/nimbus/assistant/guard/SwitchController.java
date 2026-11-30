package mobile.nimbus.assistant.guard;

import java.io.IOException;
import java.util.List;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Where the switches are pressed and read, and the front doors that ask them. Pressing needs the token
 * of a person who logged in (see the advisers' chain of section fifteen), in both directions, and the
 * name that is kept is the token's. Reading where the switches stand is open, like the other lists under /internal.
 */
@WorksWithoutAModel
@RestController
public class SwitchController implements WebMvcConfigurer {

    /** What a customer reads when the door is shut. */
    public static final String SHUT = "Our assistant is switched off at the moment, so nothing was done with this. Please try again later.";

    /**
     * @param on true to switch on, false to switch off. It must be there.
     * @param reason why, in one sentence. It is kept.
     */
    public record Press(Boolean on, String reason) {
    }

    private final Switches switches;

    public SwitchController(Switches switches) {
        this.switches = switches;
    }

    @GetMapping("/internal/switches")
    public List<Switches.Position> all() {
        return this.switches.all();
    }

    @PostMapping("/internal/switches/{name}")
    public ResponseEntity<Switches.Position> press(@PathVariable String name, @RequestBody Press press, @AuthenticationPrincipal Jwt who) {
        if (who == null) {
            // The chain lets no request without a token come this far. If somebody takes that line out, this one still stands.
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!Switches.NAMES.contains(name)) {
            return ResponseEntity.notFound().build();
        }
        // The name is the login in the token. A name in the request would be a claim, and a table of claims is no record.
        if (press.on() == null || !line(who.getSubject(), 60) || !line(press.reason(), 300)) {
            return ResponseEntity.unprocessableEntity().build();
        }
        return ResponseEntity.ok(this.switches.press(name, press.on(), press.reason().strip(), who.getSubject()));
    }

    private static boolean line(String text, int most) {
        return text != null && !text.isBlank() && text.length() <= most && text.chars().noneMatch(Character::isISOControl);
    }

    /** A door that asks one switch before anything else happens, and answers 503 with our sentence when it is off. */
    record Door(Switches switches, String name) implements HandlerInterceptor {

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
            // A stream comes back through here when it ends; by then it has its answer, and it is not asked again.
            if (request.getDispatcherType() != DispatcherType.REQUEST || !"POST".equals(request.getMethod()) || this.switches.on(this.name)) {
                return true;
            }
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write("{\"answer\": \"" + SHUT + "\"}");
            return false;
        }
    }

    /**
     * The door of the switch for every model, in front of every address of this service. It lets through only what
     * says of itself that it works without a model. The other way round, a list of the addresses that reach a model,
     * would be a list that somebody has to remember: the customer channel of section nine was not on it.
     */
    record ModelDoor(Switches switches) implements HandlerInterceptor {

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
            if (request.getDispatcherType() != DispatcherType.REQUEST || !(handler instanceof HandlerMethod address)
                    || !address.getBeanType().getPackageName().startsWith("mobile.nimbus.assistant")
                    || address.hasMethodAnnotation(WorksWithoutAModel.class)
                    || address.getBeanType().isAnnotationPresent(WorksWithoutAModel.class) || this.switches.on(Switches.MODEL)) {
                return true;
            }
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write("{\"answer\": \"" + SHUT + "\"}");
            return false;
        }
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new ModelDoor(this.switches));
        // Every door through which a customer's text reaches an agent. Reading what became of a request stays open.
        registry.addInterceptor(new Door(this.switches, Switches.SELF_SERVICE))
            .addPathPatterns("/selfservice", "/selfservice/stream", "/internal/selfservice", "/internal/selfservice/stream");
        registry.addInterceptor(new Door(this.switches, Switches.CREDITS)).addPathPatterns("/credits", "/internal/credits/runs");
    }

}
