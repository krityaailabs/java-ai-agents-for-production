package mobile.nimbus.security.privileges;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Who can do what, worked out from the repository as it is: the clients of the authorization server
 * with their scopes and the servers their tokens are for, the scope that each tool of the tools
 * server asks for, which tools write, which tools each host offers its model under any profile, and
 * the tools that run inside the assistant, where no token is asked for at all.
 *
 * <p>Every client of the authorization server gets a line. The list of hosts below is typed by hand,
 * and says only where a host keeps its settings: a client that no host of the list uses is still on
 * the map, under a name that breaks a rule, so nobody can add a client without the map seeing it.
 */
public final class PrivilegeMap {

    /** Billing, as tokens name it, and the scope with which billing writes a credit. */
    static final String BILLING = "http://localhost:8082";

    static final String BILLING_WRITES = "billing:credit";

    /** The address of the tools server, as tokens name it. */
    static final String TOOLS_SERVER = "http://localhost:8085/mcp";

    /** The assistant, as tokens name it: a person's token for it, with the scope of a decision, decides on a credit. */
    static final String ASSISTANT = "http://localhost:8080";

    /** The host of a client that the list below does not know. */
    static final String NOBODY = "(no host named for this client)";

    /** The line for the tools that are Java methods of the assistant. They reach billing as the service itself. */
    static final String OWN_PROCESS = "any model of the assistant, tools in its own process";

    /**
     * A host of this system that holds a client of the authorization server.
     *
     * @param clientIdKey the property of the assistant that names its client, or null when the client id is fixed
     * @param offeredKey the property that lists the tools it offers its model; null when no model runs under it,
     *        "*" when its model is offered every tool its token may call
     */
    record Host(String name, String clientIdKey, String clientId, String offeredKey) {
    }

    /** Where each host keeps its settings. A new host of a model is a new line here, and a new line in the map. */
    static final List<Host> HOSTS = List.of(
            new Host("self-service assistant", "nimbus.loop.client-id", null, "nimbus.loop.offered-tools"),
            new Host("credit agent", "nimbus.credits.agent.client-id", "selfservice-app", "nimbus.credits.offered-tools"),
            new Host("credit desk (no model)", "nimbus.credits.desk.client-id", null, null),
            new Host("adviser's assistant", "nimbus.assist.client-id", null, "*"),
            new Host("gateway (no model)", null, "nimbus-gateway", null),
            new Host("advisers' screen (a person logs in)", null, "advisers-screen", null),
            new Host("tools server, to billing (no model)", null, "tools-server", null));

    /**
     * One line of the map.
     *
     * @param audiences the servers a token of this client is issued for
     * @param mayCall the tools that a token of this client may call
     * @param offered the tools that the host offers its model, under any profile; empty when no model runs under it
     * @param writes what this client can change: tools among mayCall that change data, credits in billing, decisions
     * @param unconfirmed the tools among writes that a model can call with no person confirming the call
     */
    public record Line(String host, String client, Set<String> scopes, Set<String> audiences, Set<String> mayCall, Set<String> offered,
            boolean model, Set<String> writes, Set<String> unconfirmed) {

        /** What the token allows and the model is never offered: power that only a bug or a stolen token would use. */
        public Set<String> unused() {
            var unused = new TreeSet<>(this.mayCall);
            unused.removeAll(this.offered);
            return this.model ? unused : Set.of();
        }

        public String row() {
            return String.join("\t", this.host, this.client, String.join(" ", this.scopes), String.join(" ", this.audiences),
                    String.join(" ", this.mayCall), this.model ? String.join(" ", this.offered) : "(no model)", String.join(" ", unused()),
                    String.join(", ", this.writes));
        }

    }

    /** The first line of the approved map, docs/security/privileges.tsv. */
    public static final String HEADER = "host\tclient\tscopes\ttoken is for\tmay call\toffered to its model\tallowed, never offered\tchanges data";

    private PrivilegeMap() {
    }

    /** Prints the map of the repository in the folder given, and every rule it breaks. */
    public static void main(String[] arguments) {
        List<Line> lines = of(Path.of(arguments.length > 0 ? arguments[0] : ".."));
        System.out.println(HEADER);
        lines.forEach(line -> System.out.println(line.row()));
        rules(lines).forEach(rule -> System.out.println("BROKEN: " + rule));
    }

    /** The map as the repository configures it. */
    public static List<Line> of(Path repository) {
        Properties auth = properties(repository.resolve("nimbus-auth/src/main/resources/application.properties"));
        Properties tools = properties(repository.resolve("nimbus-tools/src/main/resources/application.properties"));
        Path settings = repository.resolve("nimbus-assistant/src/main/resources");
        Properties assistant = properties(settings.resolve("application.properties"));
        Map<String, Boolean> writes = writes(repository.resolve("contracts/nimbus-tools/tools-list.json"));
        // For each client id, its scopes.
        var scopes = new TreeMap<String, Set<String>>();
        String prefix = "spring.security.oauth2.authorizationserver.client.";
        for (String key : auth.stringPropertyNames()) {
            if (key.startsWith(prefix) && key.endsWith(".registration.client-id")) {
                String registration = key.substring(prefix.length(), key.length() - ".registration.client-id".length());
                scopes.put(auth.getProperty(key), words(auth.getProperty(prefix + registration + ".registration.scopes", "")));
            }
        }
        // For each tool, the scope it asks for.
        var toolScopes = new TreeMap<String, String>();
        for (String key : tools.stringPropertyNames()) {
            if (key.startsWith("nimbus.tools.scopes.")) {
                toolScopes.put(key.substring("nimbus.tools.scopes.".length()), tools.getProperty(key));
            }
        }
        // Every client gets a line: first those of a host we know, in the order of the list, then the others.
        var hosts = new ArrayList<Host>();
        var named = new TreeSet<String>();
        for (Host host : HOSTS) {
            String client = host.clientIdKey() == null ? host.clientId() : assistant.getProperty(host.clientIdKey(), host.clientId());
            // A host whose client the authorization server does not have holds nothing, and has no line.
            if (scopes.containsKey(client)) {
                hosts.add(new Host(host.name(), null, client, host.offeredKey()));
                named.add(client);
            }
        }
        scopes.keySet().stream().filter(client -> !named.contains(client)).forEach(client -> hosts.add(new Host(NOBODY, null, client, null)));

        var lines = new ArrayList<Line>();
        for (Host host : hosts) {
            String client = host.clientId();
            Set<String> granted = scopes.get(client);
            Set<String> audiences = words(auth.getProperty("nimbus.auth.resources[" + client + "]", ""));
            var mayCall = new TreeSet<String>();
            if (audiences.contains(TOOLS_SERVER)) {
                toolScopes.forEach((tool, scope) -> {
                    if (granted.contains(scope)) {
                        mayCall.add(tool);
                    }
                });
            }
            boolean model = host.offeredKey() != null;
            Set<String> offered = !model ? Set.of() : host.offeredKey().equals("*") ? mayCall : inAnyProfile(settings, host.offeredKey());
            var writing = new TreeSet<String>();
            mayCall.stream().filter(tool -> writes.getOrDefault(tool, true)).forEach(writing::add);
            // Billing is no tool, and a token for it with this scope writes credits all the same.
            if (granted.contains(BILLING_WRITES) && audiences.contains(BILLING)) {
                writing.add("credits in billing");
            }
            // Nor is the assistant's decision endpoint a tool: a token for the assistant with its scope says yes or no to a credit.
            if (granted.contains(assistant.getProperty("nimbus.credits.decide-scope", "credits:decide")) && audiences.contains(ASSISTANT)) {
                writing.add("decisions on credits");
            }
            lines.add(new Line(host.name(), client, new TreeSet<>(granted), audiences, mayCall, new TreeSet<>(offered), model, writing,
                    model ? writing : Set.of()));
        }
        ownProcess(repository.resolve("nimbus-assistant/src/main/java")).ifPresent(lines::add);
        return lines;
    }

    /**
     * What must never be true, whatever the approved map says. Each sentence is one breach.
     */
    public static List<String> rules(List<Line> lines) {
        var broken = new ArrayList<String>();
        for (Line line : lines) {
            if (line.host().equals(NOBODY)) {
                broken.add("the client " + line.client() + " of the authorization server belongs to no host that PrivilegeMap.HOSTS names");
            }
            if (line.model() && !line.unconfirmed().isEmpty()) {
                broken.add(line.host() + ": a model runs under the client " + line.client() + ", and it may call "
                        + line.unconfirmed() + ", which change data, with no person confirming the call");
            }
            for (String tool : line.offered()) {
                if (!line.mayCall().contains(tool)) {
                    broken.add(line.host() + ": offers its model " + tool + ", which its token may not call");
                }
            }
        }
        // Two hosts of a model under one client: whatever one may do, the other may do as well.
        var seen = new LinkedHashMap<String, String>();
        for (Line line : lines) {
            if (line.model()) {
                String other = seen.putIfAbsent(line.client(), line.host());
                if (other != null) {
                    broken.add(line.host() + " and " + other + " share the client " + line.client()
                            + ": each may do what the other's model is offered");
                }
            }
        }
        return broken;
    }

    /** For each tool of the contract, whether it changes data. A tool that does not say so is taken to write. */
    static Map<String, Boolean> writes(Path toolsList) {
        var writes = new TreeMap<String, Boolean>();
        JsonNode tools = JsonMapper.builder().build().readTree(toolsList.toFile());
        for (JsonNode tool : tools) {
            writes.put(tool.path("name").asString(), !tool.path("annotations").path("readOnlyHint").asBoolean(false));
        }
        return writes;
    }

    /** What a list of tools holds in application.properties and in every application-(profile).properties beside it. */
    static Set<String> inAnyProfile(Path settings, String key) {
        var all = new TreeSet<String>();
        try (Stream<Path> files = Files.list(settings)) {
            files.filter(file -> file.getFileName().toString().matches("application(-[\\w-]+)?\\.properties"))
                .forEach(file -> all.addAll(words(properties(file).getProperty(key, ""))));
        }
        catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        return all;
    }

    private static final Pattern TOOL = Pattern.compile("@Tool\\(");

    private static final Pattern METHOD = Pattern.compile("public\\s+[^(;{=]+?\\s(\\w+)\\(");

    private static final Pattern EFFECT = Pattern.compile("@Effect\\(SideEffect\\.(\\w+)\\)");

    /**
     * The tools that are Java methods of the assistant (Spring AI's @Tool). A model that is offered one calls it
     * with the service's own access to billing: no token is asked for. A tool whose @Effect is not READS_ONLY
     * changes data; one with no @Effect is listed as saying nothing.
     */
    static Optional<Line> ownProcess(Path sources) {
        if (!Files.isDirectory(sources)) {
            return Optional.empty();
        }
        var names = new TreeSet<String>();
        var writing = new TreeSet<String>();
        var unconfirmed = new TreeSet<String>();
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                Matcher tool = TOOL.matcher(text);
                while (tool.find()) {
                    Matcher method = METHOD.matcher(text);
                    if (!method.find(tool.start())) {
                        continue;
                    }
                    String name = method.group(1);
                    // The annotations of one method: from the end of whatever comes before them to its declaration.
                    int from = Math.max(Math.max(text.lastIndexOf("*/", tool.start()), text.lastIndexOf("}", tool.start())),
                            text.lastIndexOf(";", tool.start())) + 1;
                    String annotations = text.substring(from, method.start());
                    Matcher effect = EFFECT.matcher(annotations);
                    names.add(name);
                    if (!effect.find()) {
                        writing.add(name + " (says nothing)");
                    }
                    else if (!effect.group(1).equals("READS_ONLY")) {
                        writing.add(name);
                        if (!annotations.replaceAll("\\s+", "").contains("requiresConfirmation=true")) {
                            unconfirmed.add(name);
                        }
                    }
                }
            }
        }
        catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        return names.isEmpty() ? Optional.empty()
                : Optional.of(new Line(OWN_PROCESS, "(none: the service's own access)", Set.of(), Set.of(), names, names, true, writing, unconfirmed));
    }

    static Properties properties(Path file) {
        var properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        return properties;
    }

    private static Set<String> words(String text) {
        return new TreeSet<>(Arrays.stream(text.split("[\\s,]+")).filter(word -> !word.isBlank()).toList());
    }

}
