package dev.inkboard.messages.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.messages.component.MessagesComponentTestBase;
import dev.inkboard.messages.web.MessagesResource;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.ws.rs.core.Response;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Adversary, M6b round 1 (MINOR; fixed in round 1, the opt-in was removed).
 */
@RunWithApplicationComposer(mode = org.apache.openejb.junit5.ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class MinorApiAdversaryComponentTest extends MessagesComponentTestBase {

    @Inject
    private MessagesResource resource;

    private static byte[] body(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static JsonObject json(Response response) {
        return Json.createReader(new StringReader((String) response.getEntity())).readObject();
    }

    /**
     * MessagesResource.java:196-201 checks only isIntegral() and then uses number.intValue(), which
     * wraps: version 4294967297 (2^32 + 1) is taken as 1 and overwrites the message instead of
     * being refused (400) or answered with 409. Repro over HTTP: PUT with "version":4294967297 on a
     * message of version 1 -> 200.
     */
    @Test
    void aVersionOutsideTheIntRangeIsNotAcceptedAsAnotherVersion() {
        Response created = resource.create(body("{\"title\":\"V\",\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"Hallo\"}]}]}}"), null);
        JsonObject message = json(created);
        long wrapped = (1L << 32) + message.getInt("version");
        Response update = resource.update(message.getString("id"), body("{\"version\":" + wrapped
                + ",\"title\":\"V2\",\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"Hallo\"}]}]}}"), null);
        assertThat(update.getStatus()).isIn(400, 409);
    }

    /**
     * MessagesResource.java:328 decodes the body with new String(body, UTF_8), which replaces invalid
     * UTF-8 silently by U+FFFD; the message is then stored with replacement characters (and drawn as
     * placeholders). Expected: 400 invalid_json/invalid text for malformed UTF-8.
     */
    @Test
    void malformedUtf8IsRejected() {
        byte[] prefix = "{\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"a".getBytes(StandardCharsets.UTF_8);
        byte[] suffix = "b\"}]}]}}".getBytes(StandardCharsets.UTF_8);
        byte[] bodyBytes = new byte[prefix.length + 2 + suffix.length];
        System.arraycopy(prefix, 0, bodyBytes, 0, prefix.length);
        bodyBytes[prefix.length] = (byte) 0xFF;
        bodyBytes[prefix.length + 1] = (byte) 0xFE;
        System.arraycopy(suffix, 0, bodyBytes, prefix.length + 2, suffix.length);
        assertThat(resource.validate(bodyBytes).getStatus()).isEqualTo(400);
    }
}
