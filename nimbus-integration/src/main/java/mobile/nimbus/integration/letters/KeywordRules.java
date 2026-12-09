package mobile.nimbus.integration.letters;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The rules the route has used since the mail gateway went live. A letter goes to the first
 * team, in this order, that has one of its words anywhere in the text. A letter with none of
 * the words goes to the general team.
 */
public final class KeywordRules {

    static final Map<String, List<String>> WORDS = new LinkedHashMap<>();
    static {
        WORDS.put("billing", List.of("bill", "charge", "refund", "payment", "invoice"));
        WORDS.put("network", List.of("signal", "network", "coverage", "internet"));
        WORDS.put("porting", List.of("port", "pac", "leave"));
    }

    private KeywordRules() {
    }

    public static String team(String letter) {
        String text = letter.toLowerCase(Locale.ROOT);
        for (var rule : WORDS.entrySet()) {
            if (rule.getValue().stream().anyMatch(text::contains)) {
                return rule.getKey();
            }
        }
        return "general";
    }
}
