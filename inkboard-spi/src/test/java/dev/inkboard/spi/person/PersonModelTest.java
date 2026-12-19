package dev.inkboard.spi.person;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** PersonRef, PersonMarker and the deletion policy wire names. */
class PersonModelTest {

    @Test
    void sharedIsAnExplicitValueAndIdsArePositive() {
        assertThat(PersonRef.SHARED.isShared()).isTrue();
        assertThat(PersonRef.SHARED.key()).isEqualTo("shared");
        assertThat(PersonRef.of(7).key()).isEqualTo("person:7");
        assertThat(PersonRef.ofNullable(null)).isEqualTo(PersonRef.SHARED);
        assertThat(PersonRef.ofNullable(4L)).isEqualTo(PersonRef.of(4));
        assertThat(PersonRef.parseKey("person:12")).isEqualTo(PersonRef.of(12));
        assertThat(PersonRef.parseKey("shared")).isEqualTo(PersonRef.SHARED);
        assertThatThrownBy(() -> PersonRef.of(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PersonRef.parseKey("person:-1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void idStringsAreStrict() {
        assertThat(PersonRef.parseId("42")).contains(PersonRef.of(42));
        for (String bad : new String[] {"0", "-1", "01", "1e3", " 1", "", "abc", "1234567890123456789"}) {
            assertThat(PersonRef.isValidId(bad)).as(bad).isFalse();
            assertThat(PersonRef.parseId(bad)).as(bad).isEmpty();
        }
        assertThat(PersonRef.isValidId(null)).isFalse();
    }

    @Test
    void markersComeFromAFixedSetAndTwoPersonsMayNotShareOne() {
        PersonMarker dark = new PersonMarker(3, PersonMarker.Style.SOLID);
        assertThat(dark.distinctFrom(new PersonMarker(6, PersonMarker.Style.SOLID))).isTrue();
        assertThat(dark.distinctFrom(new PersonMarker(3, PersonMarker.Style.SOLID))).isFalse();
        assertThat(dark.distinctFrom(new PersonMarker(3, PersonMarker.Style.OUTLINE))).isTrue();
        assertThatThrownBy(() -> new PersonMarker(16, PersonMarker.Style.SOLID))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(PersonMarker.problem(5, PersonMarker.Style.SOLID)).isPresent();
        assertThat(PersonMarker.problem(12, PersonMarker.Style.OUTLINE)).isPresent();
        assertThat(PersonMarker.problem(3, PersonMarker.Style.STRIPED)).isPresent();
        assertThat(PersonMarker.problem(6, PersonMarker.Style.DOTTED)).isEmpty();
        assertThat(PersonMarker.problem(15, PersonMarker.Style.SOLID)).isEmpty();
        assertThat(PersonMarker.Style.parse("striped")).contains(PersonMarker.Style.STRIPED);
        assertThat(PersonMarker.Style.parse("square-ring")).contains(PersonMarker.Style.SQUARE_RING);
        assertThat(PersonMarker.Style.parse("STRIPED")).isEmpty();
        assertThat(PersonMarker.all()).hasSize(PersonMarker.COUNT).doesNotHaveDuplicates()
                .allSatisfy(m -> assertThat(PersonMarker.problem(m.tone(), m.style())).isEmpty());
    }

    @Test
    void suggestionsAreDeterministicAndPairwiseDistinctUntilExhausted() {
        List<PersonMarker> taken = new ArrayList<>();
        while (true) {
            Optional<PersonMarker> next = PersonMarker.suggest(taken);
            if (next.isEmpty()) {
                break;
            }
            for (PersonMarker other : taken) {
                assertThat(next.get().distinctFrom(other)).as(next.get() + " vs " + other).isTrue();
            }
            assertThat(PersonMarker.problem(next.get().tone(), next.get().style())).isEmpty();
            taken.add(next.get());
        }
        assertThat(taken).hasSize(PersonMarker.COUNT);
        assertThat(taken.get(0)).isEqualTo(new PersonMarker(3, PersonMarker.Style.SOLID));
        assertThat(taken.get(1)).isEqualTo(new PersonMarker(9, PersonMarker.Style.SOLID));
    }

    @Test
    void deletionPolicyWireNames() {
        assertThat(PersonDeletionPolicy.parse("shared")).contains(PersonDeletionPolicy.MOVE_TO_SHARED);
        assertThat(PersonDeletionPolicy.parse("delete")).contains(PersonDeletionPolicy.DELETE_ITEMS);
        assertThat(PersonDeletionPolicy.parse("drop")).isEmpty();
    }

    @Test
    void personsNeedPositiveIds() {
        assertThatThrownBy(() -> new Person(0, "A", "A", new PersonMarker(0, PersonMarker.Style.SOLID), 0, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new Person(3, "A", "A", new PersonMarker(0, PersonMarker.Style.SOLID), 0, true).ref())
                .isEqualTo(PersonRef.of(3));
    }
}
