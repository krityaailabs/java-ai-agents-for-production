package mobile.nimbus.assistant.replay;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeSet;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Turns a model request into a key. Two requests get the same key only when their JSON is the
 * same after sorting object fields. One changed character anywhere gives a different key.
 *
 * One exception: inside a string, a Windows line ending (CR LF) counts the same as a plain line
 * feed. Some libraries write line breaks in the style of the machine they run on, and a
 * recording made on Windows must still replay on Linux and macOS.
 */
final class RequestKey {

    private RequestKey() {
    }

    static String of(String path, JsonNode body) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update((path + "\n" + canonical(body)).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest()).substring(0, 16);
        }
        catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** The key of a body that is not valid JSON: its exact text. */
    static String ofText(String path, String text) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update((path + "\n" + text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest()).substring(0, 16);
        }
        catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static String canonical(JsonNode node) {
        var out = new StringBuilder();
        write(node, out);
        return out.toString();
    }

    private static void write(JsonNode node, StringBuilder out) {
        if (node.isObject()) {
            out.append('{');
            String separator = "";
            for (String name : new TreeSet<>(node.propertyNames())) {
                out.append(separator).append('"').append(name).append("\":");
                write(node.get(name), out);
                separator = ",";
            }
            out.append('}');
        }
        else if (node.isArray()) {
            out.append('[');
            for (int i = 0; i < node.size(); i++) {
                out.append(i == 0 ? "" : ",");
                write(node.get(i), out);
            }
            out.append(']');
        }
        else if (node.isString()) {
            out.append(JsonNodeFactory.instance.stringNode(node.asString().replace("\r\n", "\n")));
        }
        else {
            out.append(node.toString());
        }
    }

    /** The key this request would have if line endings were compared exactly. */
    static String exact(String path, JsonNode body) {
        return ofText(path, body.toString());
    }

    /** How many leading characters two canonical requests share. Used to break ties. */
    static int sharedPrefix(String a, String b) {
        int i = 0;
        while (i < Math.min(a.length(), b.length()) && a.charAt(i) == b.charAt(i)) {
            i++;
        }
        return i;
    }

    /** Lists where two requests differ, as JSON paths, in document order. */
    static List<String> differences(JsonNode recorded, JsonNode actual) {
        var found = new ArrayList<String>();
        compare("$", recorded, actual, found);
        return found;
    }

    private static void compare(String path, JsonNode recorded, JsonNode actual, List<String> found) {
        if (recorded == null || actual == null) {
            found.add(path + (recorded == null ? " is new in this request" : " is missing from this request"));
        }
        else if (recorded.isObject() && actual.isObject()) {
            var names = new TreeSet<>(recorded.propertyNames());
            names.addAll(actual.propertyNames());
            for (String name : names) {
                compare(path + "." + name, recorded.get(name), actual.get(name), found);
            }
        }
        else if (recorded.isArray() && actual.isArray()) {
            for (int i = 0; i < Math.max(recorded.size(), actual.size()); i++) {
                compare(path + "[" + i + "]", recorded.get(i), actual.get(i), found);
            }
        }
        else if (recorded.isString() && actual.isString()
                && recorded.asString().replace("\r\n", "\n").equals(actual.asString().replace("\r\n", "\n"))) {
            // the same text with different line endings is not a difference
        }
        else if (!recorded.equals(actual)) {
            found.add(path + "\n    recorded: " + recorded + "\n    received: " + actual);
        }
    }
}
