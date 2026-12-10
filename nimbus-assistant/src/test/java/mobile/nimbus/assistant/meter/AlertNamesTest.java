package mobile.nimbus.assistant.meter;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import mobile.nimbus.assistant.policy.PolicyAnswers.Answer;
import mobile.nimbus.assistant.policy.Reader;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.json.JsonMapper;

/**
 * An alert on a meter that does not exist never fires, and nobody notices. Every metric name in
 * the alert list and on the dashboard must be one that this service writes: each meter is made
 * once through the service's own observation registry, and Prometheus's page is read.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18233", "nimbus.policies.cache.enabled=true" })
class AlertNamesTest {

    static final Path ALERTS = Path.of("../docker/observe/prometheus/alerts.yml");

    static final Path DASHBOARD = Path.of("../docker/observe/grafana/dashboards/nimbus-model-cost.json");

    static final Pattern NAME = Pattern.compile("\\b((?:nimbus|gen_ai)_[a-z_]+)\\b");

    @Autowired
    ObservationRegistry observations;

    @Autowired
    PrometheusMeterRegistry prometheus;

    @Autowired
    AnswerCache cache;

    @Test
    void everyNameInTheAlertsAndOnTheDashboardIsWrittenByTheService() throws IOException {
        everyMeterOnce();
        String page = this.prometheus.scrape();

        Set<String> used = new TreeSet<>();
        used.addAll(names(Files.readString(ALERTS)));
        used.addAll(names(Files.readString(DASHBOARD)));

        assertThat(used).isNotEmpty();
        // A name is a meter, or the name of a tag that the queries group by.
        assertThat(used).allSatisfy(name -> assertThat(page).as("the page of the meters has " + name)
            .containsPattern("(?m)^" + Pattern.quote(name) + "[{ ]|[{,]" + Pattern.quote(name) + "=\""));
    }

    static Set<String> names(String text) {
        Set<String> names = new TreeSet<>();
        Matcher found = NAME.matcher(text);
        while (found.find()) {
            names.add(found.group(1));
        }
        return names;
    }

    /** One task with one priced model call, one that is not priced, one failed call, and a cache hit and miss. */
    void everyMeterOnce() {
        var task = new Task("assist");
        Observation.createNotStarted(new Task.Convention(), () -> task, this.observations).observe(() -> {
            call("gpt-6-luna", 200);
            call("gpt-6.1-terra", 200);
            call("gpt-6-luna", 429);
        });
        for (int i = 0; i < 2; i++) {
            this.cache.answer("How much does it cost to pause my plan?", Reader.CUSTOMER, "v4", AnswerCacheTest.PIECES,
                    () -> new Answer("It costs ₹99.", true, List.of()));
        }
    }

    void call(String model, int status) {
        var call = new ModelCall(model);
        call.reply(new Reply(status, List.of(), new Usage(0, 0, JsonMapper.builder().build().readTree(ModelMeterTest.CALL), model,
                "default"), status == 200 ? null : "HTTP " + status));
        Observation observation = Observation.createNotStarted(new ModelCall.Convention(), () -> call, this.observations).start();
        if (status != 200) {
            observation.error(new MeteredModel.ModelCallFailed(status, "refused"));
        }
        observation.stop();
    }
}
