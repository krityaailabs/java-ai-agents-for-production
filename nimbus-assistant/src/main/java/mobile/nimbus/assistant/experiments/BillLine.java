package mobile.nimbus.assistant.experiments;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The one-line reply that the fixed form asks for, as a Java value that code can check. */
public record BillLine(BigDecimal amount, String currency, LocalDate due, String status) {

    private static final Pattern FORM = Pattern.compile(
            "AMOUNT=(\\d+\\.\\d{2}) CURRENCY=([A-Z]{3}) DUE=(\\d{4}-\\d{2}-\\d{2}) STATUS=(PAID|UNPAID|DISPUTED)");

    /**
     * @throws IllegalArgumentException when the text is anything other than one line in that form
     */
    public static BillLine parse(String text) {
        Matcher matcher = FORM.matcher(text.strip());
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Not in the agreed form: " + text);
        }
        try {
            return new BillLine(new BigDecimal(matcher.group(1)), matcher.group(2),
                    LocalDate.parse(matcher.group(3)), matcher.group(4));
        }
        catch (DateTimeParseException ex) {
            // The pattern accepts 2026-13-40. The calendar does not.
            throw new IllegalArgumentException("Not a real date: " + text, ex);
        }
    }
}
