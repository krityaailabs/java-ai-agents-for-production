package mobile.nimbus.assistant.desk;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Run with curl, for example: curl -s "localhost:8080/desk/compare?approach=agent&takes=3" */
@RestController
public class ComparisonController {

    private final Comparison comparison;

    public ComparisonController(Comparison comparison) {
        this.comparison = comparison;
    }

    @GetMapping(path = "/desk/compare", produces = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8")
    public String compare(@RequestParam(defaultValue = "agent") String approach,
            @RequestParam(defaultValue = "3") int takes, @RequestParam(defaultValue = "false") boolean recordedSpeed,
            @RequestParam(defaultValue = "false") boolean showWrong) {
        return this.comparison.run(approach, takes, recordedSpeed, showWrong);
    }
}
