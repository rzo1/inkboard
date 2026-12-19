package dev.inkboard.calendar.ical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.calendar.model.FeedProblem;
import dev.inkboard.calendar.testsupport.Fixtures;
import org.junit.jupiter.api.Test;

class ICalReaderTest {

    @Test
    void readsComponentsWithUnquotedParametersAndUnfoldedValues() throws Exception {
        String ics = "﻿BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:1\r\n"
                + "DTSTART;TZID=\"W. Europe Standard Time\":20261207T090000\r\n"
                + "SUMMARY:Ein langer Ti\r\n tel mit Fal\r\n\ttung\r\n"
                + "ATTENDEE;ROLE=REQ-PARTICIPANT;CN=\"Müller, Max\":mailto:max@example.org\r\n"
                + "BEGIN:VALARM\r\nACTION:DISPLAY\r\nTRIGGER:-PT5M\r\nEND:VALARM\r\n"
                + "END:VEVENT\r\nEND:VCALENDAR\r\n";

        ICalReader.Result result = ICalReader.read(ics, "src");

        assertThat(result.problems()).isEmpty();
        RawComponent event = result.components().getFirst();
        assertThat(event.name()).isEqualTo("VEVENT");
        assertThat(event.first("dtstart").param("tzid")).isEqualTo("W. Europe Standard Time");
        assertThat(event.value("SUMMARY")).isEqualTo("Ein langer Titel mit Faltung");
        assertThat(event.first("ATTENDEE").param("CN")).isEqualTo("Müller, Max");
        assertThat(event.first("ATTENDEE").value()).isEqualTo("mailto:max@example.org");
        assertThat(event.children()).extracting(RawComponent::name).containsExactly("VALARM");
    }

    @Test
    void acceptsLfOnlyLineEndings() throws Exception {
        ICalReader.Result result = ICalReader.read(Fixtures.text("ics/timezones-lf.ics"), "src");

        assertThat(result.problems()).isEmpty();
        assertThat(result.components()).filteredOn(c -> c.name().equals("VTIMEZONE")).hasSize(3);
        assertThat(result.components()).filteredOn(c -> c.name().equals("VEVENT")).hasSize(8);
    }

    @Test
    void htmlIsRejectedWithAClearMessage() {
        assertThatThrownBy(() -> ICalReader.read(Fixtures.text("ics/not-ical.html"), "src"))
                .isInstanceOf(ICalParseException.class)
                .hasMessageStartingWith("Not an iCalendar document")
                .hasMessageContaining("<!DOCTYPE html>");
        assertThatThrownBy(() -> ICalReader.read("", "src")).isInstanceOf(ICalParseException.class);
        assertThatThrownBy(() -> ICalReader.read(null, "src")).isInstanceOf(ICalParseException.class);
    }

    @Test
    void mismatchedEndSkipsOnlyThatComponent() throws Exception {
        String ics = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:a\r\nDTSTART:20261201T100000Z\r\nEND:VTODO\r\n"
                + "BEGIN:VEVENT\r\nUID:b\r\nDTSTART:20261202T100000Z\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n";

        ICalReader.Result result = ICalReader.read(ics, "feed.ics");

        assertThat(result.components()).extracting(c -> c.value("UID")).containsExactly("b");
        assertThat(result.problems()).extracting(FeedProblem::uid).contains("a");
        assertThat(result.problems()).filteredOn(p -> p.uid().equals("a")).extracting(FeedProblem::message)
                .singleElement().asString().contains("END:VTODO where END:VEVENT was expected");
        assertThat(result.problems()).allSatisfy(p -> assertThat(p.source()).isEqualTo("feed.ics"));
    }

    @Test
    void componentsNestedDeeperThanTheLimitAreSkippedBeforeIcal4jSeesThem() throws Exception {
        StringBuilder deep = new StringBuilder("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:deep\r\n");
        int levels = ICalReader.MAX_DEPTH; // VCALENDAR + VEVENT + MAX_DEPTH = two over the limit
        deep.append("BEGIN:X-N\r\n".repeat(levels)).append("END:X-N\r\n".repeat(levels));
        deep.append("END:VEVENT\r\nBEGIN:VEVENT\r\nUID:ok\r\nBEGIN:VALARM\r\nACTION:DISPLAY\r\nEND:VALARM\r\n"
                + "END:VEVENT\r\nEND:VCALENDAR\r\n");

        ICalReader.Result result = ICalReader.read(deep.toString(), "feed.ics");

        assertThat(result.components()).extracting(c -> c.value("UID")).containsExactly("ok");
        assertThat(result.problems()).filteredOn(p -> p.uid().equals("deep")).extracting(FeedProblem::message)
                .singleElement().asString().contains("nested deeper than " + ICalReader.MAX_DEPTH);
    }

    @Test
    void nestingUpToTheLimitIsReadNormally() throws Exception {
        int levels = ICalReader.MAX_DEPTH - 2; // VCALENDAR + VEVENT + levels = exactly the limit
        String ics = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:a\r\n" + "BEGIN:X-N\r\n".repeat(levels)
                + "END:X-N\r\n".repeat(levels) + "END:VEVENT\r\nEND:VCALENDAR\r\n";

        ICalReader.Result result = ICalReader.read(ics, "feed.ics");

        assertThat(result.components()).extracting(c -> c.value("UID")).containsExactly("a");
        assertThat(result.problems()).isEmpty();
    }

    @Test
    void problemListKeepsTheFirstFiftyPlusOneSummary() throws Exception {
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR\r\n");
        for (int i = 0; i < 120; i++) {
            ics.append("BEGIN:VEVENT\r\nUID:e").append(i).append("\r\nEND:VTODO\r\n");
        }
        ics.append("BEGIN:VEVENT\r\nUID:ok\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n");

        ICalReader.Result result = ICalReader.read(ics.toString(), "feed.ics");

        assertThat(result.components()).extracting(c -> c.value("UID")).containsExactly("ok");
        assertThat(result.problems()).hasSize(ProblemList.MAX + 1);
        assertThat(result.problems().getLast().message()).startsWith("… and ").contains("more problems");
        // 121 problems: the "malformed document" note plus one per broken event
        assertThat(result.problems().getLast().message()).contains("and " + (121 - ProblemList.MAX) + " more");
    }

    @Test
    void componentNamesAreCaseInsensitive() throws Exception {
        String ics = "begin:vcalendar\nBegin:VEvent\nuid:x\ndtstart:20261202T100000Z\nend:vevent\nEND:vCalendar\n";

        ICalReader.Result result = ICalReader.read(ics, "feed.ics");

        assertThat(result.components()).extracting(RawComponent::name).containsExactly("VEVENT");
        assertThat(result.components().getFirst().value("UID")).isEqualTo("x");
        assertThat(result.problems()).isEmpty();
    }

    @Test
    void garbageBeforeTheCalendarIsTolerated() throws Exception {
        String ics = "HTTP junk\r\nBEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:a\r\nDTSTART:20261201T100000Z\r\n"
                + "END:VEVENT\r\nEND:VCALENDAR\r\n";

        ICalReader.Result result = ICalReader.read(ics, "src");

        assertThat(result.components()).extracting(c -> c.value("UID")).containsExactly("a");
    }

    @Test
    void serializationRoundTripsThroughTheReader() throws Exception {
        String ics = "BEGIN:VCALENDAR\r\nBEGIN:VTIMEZONE\r\nTZID:Custom; Zone\r\nBEGIN:STANDARD\r\n"
                + "DTSTART:16010101T000000\r\nTZOFFSETFROM:+0100\r\nTZOFFSETTO:+0100\r\nEND:STANDARD\r\n"
                + "END:VTIMEZONE\r\nEND:VCALENDAR\r\n";
        RawComponent tz = ICalReader.read(ics, "src").components().getFirst();

        RawComponent again = ICalReader.read("BEGIN:VCALENDAR\r\n" + tz.toIcs() + "END:VCALENDAR\r\n", "src")
                .components().getFirst();

        assertThat(again).isEqualTo(tz);
    }

    @Test
    void unfoldHandlesAllLineEndings() {
        assertThat(ICalReader.unfold("A:1\r\n 2\nB:3\r C:4\n\n")).containsExactly("A:12", "B:3C:4");
    }
}
