package dev.inkboard.messages.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.doc.Paragraph;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.Run;
import dev.inkboard.messages.doc.TextSize;
import dev.inkboard.messages.gallery.DemoMessages;
import dev.inkboard.messages.store.Message;
import dev.inkboard.messages.widget.MessageWidget;
import dev.inkboard.messages.widget.RefreshCounter;
import dev.inkboard.spi.render.BundledFonts;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Rotation "per refresh" is documented as "one step per device fetch" (RefreshCounter javadoc). The counter key built in {@code MessageWidget.render}
 * (MessageWidget.java:149) is {@code config | width x height | zone}: it contains nothing that
 * identifies the target. Two Kindles of the same model (1072x1448, Europe/Berlin) with the same
 * widget configuration share ONE counter, so every fetch of device B advances the rotation of
 * device A. With two messages and interleaved fetches (A, B, A, B, ...), device A gets counters
 * 0, 2, 4, ... and shows the same message forever; device B never sees the other one either.
 *
 * <p>Expected: each target rotates through its eligible messages on its own fetches.
 */
class RefreshRotationPerTargetAdversaryTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void eachDeviceRotatesThroughTheMessagesOnItsOwnFetches() {
        Message first = DemoMessages.message("00000000-0000-0000-0000-000000000001", "Eins",
                RichDocument.of(Paragraph.of(Align.LEFT, new Run("Eins", true, false, false, TextSize.XL))));
        Message second = DemoMessages.message("00000000-0000-0000-0000-000000000002", "Zwei",
                RichDocument.of(Paragraph.of(Align.LEFT, new Run("Zwei zwei zwei", false, false, true, TextSize.M))));
        MessageWidget widget = new MessageWidget(DemoMessages.service(List.of(first, second)), new RefreshCounter());
        JsonObject config = widget.configSchema().resolve(Json.createObjectBuilder().add("rotation", "refresh").build());

        Instant t = Instant.parse("2026-12-07T06:00:00Z");
        List<byte[]> deviceA = new ArrayList<>();
        for (int fetch = 0; fetch < 6; fetch++) {
            // device A fetches, one minute later device B (same model, same layout config)
            deviceA.add(render(widget, config, t, "target-a"));
            render(widget, config, t.plusSeconds(60), "target-b");
            t = t.plusSeconds(300);
        }
        long distinct = deviceA.stream().map(Arrays::hashCode).distinct().count();
        assertThat(distinct).as("device A must see both messages over 6 of its own fetches").isEqualTo(2);
    }

    /**
     * A device fetch of the given target, as the Kindle endpoint renders it: the core records last
     * seen = render instant, and marks the render as the device's own with the target's id
     * (RenderService.deviceContext). Changed by the builder in round 1: the original helper gave
     * both devices identical contexts (no target id, no device marker), which no implementation can
     * tell apart; the two devices of the scenario are now really two targets.
     */
    private static byte[] render(MessageWidget widget, JsonObject config, Instant now, String targetId) {
        RenderContext ctx = RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, BERLIN, null, null))
                .targetId(targetId).deviceRender(true)
                .clock(Clock.fixed(now, ZoneOffset.UTC)).lastSeen(now).fonts(BundledFonts.get()).build();
        BufferedImage image = new BufferedImage(600, 300, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 600, 300);
        TextPainter.applyHints(g);
        widget.render(g, new Rectangle(0, 0, 600, 300), config, ctx);
        g.dispose();
        return ((DataBufferByte) image.getRaster().getDataBuffer()).getData().clone();
    }
}
