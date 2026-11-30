package mobile.nimbus.assistant.guard;

import java.time.Instant;
import java.util.List;

import mobile.nimbus.assistant.guard.HandOvers.HandOver;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The advisers' side of a hand-over: the list of questions that wait for them, and the address where one is
 * closed. Both need an adviser's token (see the advisers' login of section fifteen): the list holds what
 * customers wrote, and the name written down when one is closed is the token's.
 */
@WorksWithoutAModel
@RestController
public class HandOverController {

    /** What the adviser did about it, in a sentence. It is kept. */
    public record Closure(String note) {
    }

    private final HandOvers handOvers;

    public HandOverController(HandOvers handOvers) {
        this.handOvers = handOvers;
    }

    @GetMapping("/internal/handovers")
    public List<HandOver> open() {
        return this.handOvers.open();
    }

    @PostMapping("/internal/handovers/{id}/closure")
    public ResponseEntity<HandOver> close(@PathVariable long id, @RequestBody Closure closure, @AuthenticationPrincipal Jwt adviser) {
        if (adviser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String by = adviser.getSubject();
        if (by == null || by.isBlank() || by.length() > 60 || by.chars().anyMatch(Character::isISOControl)) {
            return ResponseEntity.unprocessableEntity().build();
        }
        if (closure.note() == null || closure.note().isBlank() || closure.note().length() > 300
                || closure.note().chars().anyMatch(Character::isISOControl)) {
            return ResponseEntity.unprocessableEntity().build();
        }
        if (this.handOvers.find(id).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        boolean yours = this.handOvers.close(id, by, closure.note().strip(), Instant.now());
        // Closed already, by this adviser or another: 409, with the row that says by whom.
        return ResponseEntity.status(yours ? HttpStatus.OK : HttpStatus.CONFLICT).body(this.handOvers.find(id).orElseThrow());
    }

}
