package mobile.nimbus.assistant.meter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Which feature of the product a request belongs to, by its path. A feature is what the business
 * pays for: the customers' self-service answers, the advisers' assistant, the answers from our
 * rules. A short, fixed list, so that it can be a tag on a meter.
 *
 * @param features for each feature, the paths of its requests
 * @param oneRun the features whose request is one run of a loop, so that the run's stop reason is
 *        how the request ended
 */
@ConfigurationProperties("nimbus.meter")
public record Features(Map<String, List<String>> features, List<String> oneRun) {

    private record Rule(String feature, PathPattern pattern) {
    }

    public Features {
        features = features == null ? Map.of() : Map.copyOf(features);
        oneRun = oneRun == null ? List.of() : List.copyOf(oneRun);
    }

    public boolean oneRun(String feature) {
        return this.oneRun.contains(feature);
    }

    /** The feature of a path, or nothing for a path that no feature names: a health check, a meter. */
    public Optional<String> of(String path) {
        PathContainer container = PathContainer.parsePath(path);
        return rules().stream().filter(rule -> rule.pattern().matches(container)).map(Rule::feature).findFirst();
    }

    private List<Rule> rules() {
        var rules = new ArrayList<Rule>();
        this.features.forEach((feature, paths) -> paths
            .forEach(path -> rules.add(new Rule(feature, PathPatternParser.defaultInstance.parse(path)))));
        // The most specific pattern first, whatever the order of the properties.
        rules.sort((a, b) -> PathPattern.SPECIFICITY_COMPARATOR.compare(a.pattern(), b.pattern()));
        return rules;
    }
}
