package dev.inkboard.messages.gallery;

import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.doc.Paragraph;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.Run;
import dev.inkboard.messages.doc.TextSize;
import dev.inkboard.messages.schedule.Schedule;
import dev.inkboard.messages.store.Message;
import dev.inkboard.messages.store.MessageService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The demo messages of the gallery and of render tests, served by an in-memory {@link MessageService}. */
public final class DemoMessages {

    private DemoMessages() {
    }

    static Run r(String text) {
        return Run.plain(text);
    }

    static Run r(String text, String style, TextSize size) {
        return new Run(text, style.contains("b"), style.contains("i"), style.contains("u"), size);
    }

    /** Welcome text with mixed styles. */
    public static RichDocument welcomeDe() {
        return RichDocument.of(
                Paragraph.of(Align.CENTER, r("Willkommen ", "b", TextSize.XL), r("zuhause!", "bi", TextSize.XL)),
                Paragraph.of(Align.CENTER, r("Schön, dass ihr da seid. ", "", TextSize.M),
                        r("Heute gibt es Kuchen", "u", TextSize.M), r(" in der Küche.", "", TextSize.M)),
                Paragraph.bullet(r("Schuhe ausziehen", "", TextSize.M)),
                Paragraph.bullet(r("WLAN: ", "", TextSize.M), r("Gäste-Netz", "b", TextSize.M)),
                Paragraph.of(Align.RIGHT, r("– Anna & Ben", "i", TextSize.S)));
    }

    public static RichDocument welcomeEn() {
        return RichDocument.of(
                Paragraph.of(Align.CENTER, r("Welcome ", "b", TextSize.XL), r("home!", "bi", TextSize.XL)),
                Paragraph.of(Align.CENTER, r("So glad you are here. ", "", TextSize.M),
                        r("There is cake", "u", TextSize.M), r(" in the kitchen.", "", TextSize.M)),
                Paragraph.bullet(r("Shoes off, please", "", TextSize.M)),
                Paragraph.bullet(r("Wi-Fi: ", "", TextSize.M), r("Guest network", "b", TextSize.M)),
                Paragraph.of(Align.RIGHT, r("– Anna & Ben", "i", TextSize.S)));
    }

    /** Centered greeting with hearts. */
    public static RichDocument greeting(boolean german) {
        return RichDocument.of(
                Paragraph.of(Align.CENTER, r(german ? "Alles Liebe" : "With love", "b", TextSize.XL)),
                Paragraph.of(Align.CENTER, r("♥ ", "", TextSize.L),
                        r(german ? "zum Geburtstag, Mama" : "on your birthday, Mum", "i", TextSize.L),
                        r(" ♥", "", TextSize.L)));
    }

    /** A long text that has to shrink. */
    public static RichDocument longText() {
        return RichDocument.of(
                Paragraph.of(Align.LEFT, r("Liebe Familie,", "b", TextSize.L)),
                Paragraph.of(Align.LEFT, r("diese Woche ist viel los: Montag kommt der Schornsteinfeger zwischen acht und "
                        + "zehn Uhr, Dienstag ist Elternabend in der Grundschule, Mittwoch holt Oma die Kinder ab und am "
                        + "Donnerstag wird der Gelbe Sack abgeholt. Bitte denkt an die Brotdosen, die Turnbeutel und an "
                        + "die Blumen auf dem Balkon – die Tomaten brauchen jeden Abend Wasser. Übrigens: Die Äpfel im Keller "
                        + "müssen bald gegessen werden, sonst werden sie schrumpelig.", "", TextSize.M)),
                Paragraph.bullet(r("Freitag: Pizza-Abend", "", TextSize.M)),
                Paragraph.bullet(r("Samstag: Ausflug zum Neckar", "", TextSize.M)),
                Paragraph.of(Align.RIGHT, r("Euer Papa ♥", "i", TextSize.M)));
    }

    /** Every symbol with a vector fallback, plus characters the font lacks. */
    public static RichDocument symbols() {
        return RichDocument.of(
                Paragraph.of(Align.CENTER, r("♥ ♡ ❤\ufe0f ★ ☆ ☀ ☺ ✓ ● → ← ↑ ↓ ❄", "", TextSize.L)),
                Paragraph.of(Align.CENTER, r("Nicht im Font: 🎉 👍🏽 שלום", "", TextSize.M)));
    }

    public static Message message(String id, String title, RichDocument content) {
        return new Message(id, title, content, true, List.of(), Schedule.ALWAYS, 1, Instant.EPOCH, Instant.EPOCH);
    }

    /** A message addressed to persons (ids of {@link #persons()}). */
    public static Message message(String id, String title, RichDocument content, List<Long> addressees) {
        return new Message(id, title, content, true, List.of(), addressees, Schedule.ALWAYS, 1, Instant.EPOCH,
                Instant.EPOCH);
    }

    /** The demo household: Anna (dark solid badge) and Ben (lighter solid badge), as in the other galleries. */
    public static List<dev.inkboard.spi.person.Person> persons() {
        return List.of(
                new dev.inkboard.spi.person.Person(1, "Anna", "AN",
                        new dev.inkboard.spi.person.PersonMarker(3, dev.inkboard.spi.person.PersonMarker.Style.SOLID),
                        0, true),
                new dev.inkboard.spi.person.Person(2, "Ben", "BE",
                        new dev.inkboard.spi.person.PersonMarker(9, dev.inkboard.spi.person.PersonMarker.Style.SOLID),
                        1, true));
    }

    /** "Viel Erfolg bei der Mathearbeit!" for one child. */
    public static RichDocument goodLuck(boolean german) {
        return RichDocument.of(
                Paragraph.of(Align.CENTER, r(german ? "Viel Erfolg" : "Good luck", "b", TextSize.XL)),
                Paragraph.of(Align.CENTER, r(german ? "bei der Mathearbeit heute! ★" : "with the maths test today! ★",
                        "", TextSize.L)));
    }

    /** A message service that serves fixed messages without a database. */
    public static MessageService service(List<Message> messages) {
        return new MessageService() {
            @Override
            public List<Message> messages() {
                return messages;
            }

            @Override
            public List<Message> enabledMessages() {
                return messages.stream().filter(Message::enabled).toList();
            }

            @Override
            public Optional<Message> find(String id) {
                return messages.stream().filter(m -> m.id().equals(id)).findFirst();
            }

            @Override
            public List<String> tags() {
                return messages.stream().flatMap(m -> m.tags().stream()).distinct().sorted().toList();
            }
        };
    }
}
