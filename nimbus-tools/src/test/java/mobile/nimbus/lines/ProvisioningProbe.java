package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.lines.Recorded.Example;

import org.junit.jupiter.api.Test;
import org.xmlunit.builder.DiffBuilder;
import org.xmlunit.diff.Diff;
import org.xmlunit.diff.Difference;

/**
 * Asks a running provisioning platform every recorded request and compares what it says with
 * the recording. Its name does not end in Test, so the build does not run it. See
 * contracts/provisioning/README.md for when and how it is run.
 *
 * It uses none of our client: the JDK's HTTP client sends the recorded bytes. So a failure here
 * is a statement about the platform, and not about our code.
 */
class ProvisioningProbe {

    static final String PLATFORM = System.getProperty("nimbus.provisioning.probe");

    static final boolean WRITE = Boolean.getBoolean("nimbus.contract.write");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    @Test
    void thePlatformStillSaysWhatWeRecorded() throws Exception {
        assertThat(PLATFORM).as("Name the platform: -Dnimbus.provisioning.probe=http://localhost:8083/ws/provisioning").isNotBlank();
        Example busy = Recorded.example("busy");
        List<String> differences = new ArrayList<>();
        if (WRITE) {
            // The fault that comes when it likes is recorded first: the other cases are asked past it.
            for (int attempt = 1; attempt <= 6; attempt++) {
                HttpResponse<String> answer = send(busy.request());
                if (answer.statusCode() == busy.status()) {
                    // Another HTTP 500 is not the busy fault: it is not recorded as one.
                    assertThat(saysBusy(answer.body())).as("HTTP %d, but not the busy fault: %s", busy.status(), whatItSaid(answer)).isTrue();
                    write(busy, answer);
                    break;
                }
            }
        }
        for (Example example : Recorded.examples()) {
            if (WRITE && example.nowAndThen()) {
                continue;
            }
            HttpResponse<String> answer = null;
            // The busy fault comes when it likes. It is waited for where it is the example, and asked past where it is not.
            for (int attempt = 1; attempt <= 6; attempt++) {
                answer = send(example.request());
                if (same(answer, busy) == example.nowAndThen()) {
                    break;
                }
            }
            if (WRITE) {
                write(example, answer);
                continue;
            }
            if (example.nowAndThen() && !same(answer, example)) {
                differences.add(example.name() + ": asked six times, and the recorded answer did not come once");
            }
            else if (answer.statusCode() != example.status()) {
                differences.add(example.name() + ": HTTP " + example.status() + " was recorded, and it answered HTTP " + answer.statusCode()
                        + whatItSaid(answer));
            }
            else if (!answer.headers().firstValue("Content-Type").orElse("").startsWith("text/xml")) {
                // SOAP 1.1 is text/xml, and our client reads nothing else, whatever the body says.
                differences.add(example.name() + ": text/xml was recorded, and it answered as "
                        + answer.headers().firstValue("Content-Type").orElse("nothing"));
            }
            else {
                for (Difference difference : compare(example.response(), answer.body()).getDifferences()) {
                    // What differs, and where: the path in the answer, or in the recording when the answer has no such place.
                    String what = difference.getComparison().toString().replaceFirst(" - comparing .*", "");
                    String where = difference.getComparison().getTestDetails().getXPath();
                    differences.add(example.name() + ": " + what + " at "
                            + (where != null ? where : difference.getComparison().getControlDetails().getXPath()));
                }
            }
        }

        assertThat(differences).as("The platform at %s does not say what contracts/provisioning says", PLATFORM).isEmpty();
    }

    /** Record mode: the body goes into the example's file, and the status into the list of examples. */
    private static void write(Example example, HttpResponse<String> answer) throws Exception {
        Files.writeString(example.responseFile(), answer.body().strip().replace("\r\n", "\n") + "\n");
        Recorded.status(example.name(), answer.statusCode());
    }

    /** The busy fault is the one that says busy in its fault string. */
    static boolean saysBusy(String body) {
        return body.matches("(?is).*<faultstring>[^<]*busy[^<]*</faultstring>.*");
    }

    private static String whatItSaid(HttpResponse<String> answer) {
        return ": " + answer.body().replaceAll("(?s)<\\?xml[^>]*>|<[^>]+>", " ").replaceAll("\\s+", " ").strip();
    }

    private static boolean same(HttpResponse<String> answer, Example example) {
        return answer.statusCode() == example.status() && !compare(example.response(), answer.body()).hasDifferences();
    }

    /** Two documents are the same when they say the same: the indentation and the names of the prefixes may differ. */
    private static Diff compare(String recorded, String answered) {
        try {
            return DiffBuilder.compare(recorded).withTest(answered).ignoreWhitespace().checkForSimilar().build();
        }
        catch (RuntimeException notXml) {
            return DiffBuilder.compare(recorded).withTest("<not-xml/>").build();
        }
    }

    private HttpResponse<String> send(String envelope) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(PLATFORM))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "text/xml; charset=utf-8")
            .header("SOAPAction", "\"\"")
            .POST(HttpRequest.BodyPublishers.ofString(envelope))
            .build();
        return this.http.send(request, HttpResponse.BodyHandlers.ofString());
    }

}
