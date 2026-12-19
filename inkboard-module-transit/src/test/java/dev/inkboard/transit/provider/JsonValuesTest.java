package dev.inkboard.transit.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Provider JSON is untrusted: deep nesting is a PARSE error, never a StackOverflowError. */
class JsonValuesTest {

    @Test
    void deeplyNestedJsonIsAParseErrorNotAStackOverflow() {
        String hostile = "{\"a\":" + "[".repeat(1_000_000) + "]".repeat(1_000_000) + "}";

        assertThatThrownBy(() -> JsonValues.parseObject(hostile))
                .isInstanceOfSatisfying(TransitProviderException.class, e -> {
                    assertThat(e.kind()).isEqualTo(TransitProviderException.Kind.PARSE);
                    assertThat(e.providerWide()).isTrue();
                });
    }

    @Test
    void nestingUpToTheLimitAndBracketsInsideStringsAreFine() {
        String deep = "{\"a\":" + "[".repeat(JsonValues.MAX_DEPTH - 1) + "]".repeat(JsonValues.MAX_DEPTH - 1) + "}";
        assertThat(JsonValues.parseObject(deep).containsKey("a")).isTrue();

        String text = "{\"t\":\"" + "[{".repeat(200) + "\\\"[\"}";
        assertThat(JsonValues.parseObject(text).getString("t")).startsWith("[{[{");
        assertThat(JsonValues.tooDeep("[".repeat(JsonValues.MAX_DEPTH + 1))).isTrue();
    }
}
