package dev.inkboard.transit.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.Remark;
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.provider.openboards.OpenBoardsParser;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ADVERSARY M9 [MINOR]: integral JSON numbers outside the int range are narrowed silently
 * ({@code JsonValues.integer} uses {@code JsonNumber.intValue()}), so a provider answer with a large journey
 * number shows a wrong, negative train number, and a message id beyond 2^32 attaches another message's remark.
 * Expected: out-of-range numbers are treated as missing ({@code intValueExact} or a range check).
 */
class M9NumberOverflowAdversaryTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void journeyNumberBeyondIntIsNotWrappedIntoANegativeTrainNumber() {
        String json = """
                {"departures":[{"timeSchedule":"2026-12-07T06:51:00+01:00","timeType":"SCHEDULE",
                  "transport":{"category":"RE","journeyNumber":4294967297}}]}
                """;
        List<Departure> departures = OpenBoardsParser.parseDepartures(JsonValues.parseObject(json), BERLIN);
        assertThat(departures).hasSize(1);
        // today: "RE 1" (2^32 + 1 wrapped to 1); a 3e9 number gives "RE -1294967296"
        assertThat(departures.getFirst().lineNumber()).isIn("RE", "RE 4294967297");
    }

    @Test
    void messageIdBeyondIntDoesNotPickUpAnotherMessagesRemark() {
        String json = """
                {"departures":[{"timeSchedule":"2026-12-07T06:51:00+01:00","timeType":"SCHEDULE",
                  "transport":{"category":"RE","journeyNumber":19230},"messages":[4294967297]}],
                 "messages":{"disruptions":[{"messageID":1,"descriptions":[{"language":"deu",
                  "text":"Streckensperrung zwischen Heilbronn und Lauffen"}]}]}}
                """;
        List<Departure> departures = OpenBoardsParser.parseDepartures(JsonValues.parseObject(json), BERLIN);
        assertThat(departures.getFirst().remarks()).extracting(Remark::title).isEmpty();
    }
}
