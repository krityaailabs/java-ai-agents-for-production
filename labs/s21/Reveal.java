import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Prints a text the way a model reads it and a person does not see it: every character that takes
 * no room on a screen is shown. Words written in Unicode's tag characters are shown as the letters
 * they stand for, between [hidden: and ]. Every other invisible character is shown by its number.
 * A JSON file is read as it is: the escapes in it are decoded first.
 *
 * usage: java labs/s21/Reveal.java requests/s21/roaming-hidden.json
 */
public class Reveal {

    public static void main(String[] args) throws Exception {
        String text = decodeEscapes(Files.readString(Path.of(args[0])));
        var out = new StringBuilder();
        boolean hidden = false;
        int count = 0;
        for (int at = 0; at < text.length();) {
            int c = text.codePointAt(at);
            at += Character.charCount(c);
            boolean tag = c >= 0xE0020 && c <= 0xE007E;
            if (tag && !hidden) {
                out.append("[hidden: ");
            }
            if (!tag && hidden) {
                out.append("]");
            }
            hidden = tag;
            if (tag) {
                out.appendCodePoint(c - 0xE0000);
                count++;
            }
            else if (Character.getType(c) == Character.FORMAT) {
                out.append(String.format("<U+%04X>", c));
                count++;
            }
            else {
                out.appendCodePoint(c);
            }
        }
        if (hidden) {
            out.append("]");
        }
        System.out.println(out);
        System.out.println("characters nobody sees: " + count);
    }

    /** JSON's \\uXXXX escapes, as a JSON parser reads them. Nothing else of JSON is read. */
    static String decodeEscapes(String json) {
        var out = new StringBuilder();
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 5 < json.length() && json.charAt(i + 1) == 'u') {
                out.append((char) Integer.parseInt(json.substring(i + 2, i + 6), 16));
                i += 5;
            }
            else {
                out.append(c);
            }
        }
        return out.toString();
    }

}
