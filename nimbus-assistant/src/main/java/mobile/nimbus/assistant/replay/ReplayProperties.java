package mobile.nimbus.assistant.replay;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param mode replay, record or off
 * @param port where the local replay server listens
 * @param upstream the provider that record mode forwards to
 * @param dir where record mode writes recordings, relative to the working directory
 * @param label file-name prefix for new recordings, for example s00
 * @param maxDelayMs the longest replay will wait when asked to replay at recorded speed
 * @param recordedSpeed replay every answer as slowly as the real one arrived
 * @param failFirst for practising retries: answer the first N arrivals of each request with an error
 * @param failStatus the HTTP status of those injected errors; 503 when not set
 * @param failOnly when set, only requests whose key starts with this text get injected errors
 * @param rerecord in record mode, call the provider even for a request that already has a recording
 * @param localUpstream where record mode sends requests for the local model, which arrive under /local/
 *     (section 24); none when not set
 */
@ConfigurationProperties("nimbus.replay")
public record ReplayProperties(String mode, int port, String upstream, String dir, String label, long maxDelayMs,
        boolean recordedSpeed, int failFirst, int failStatus, String failOnly, boolean rerecord, String localUpstream) {
}
