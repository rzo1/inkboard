package dev.inkboard.core.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.person.PersonData;
import dev.inkboard.core.person.PersonService;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.FixtureHooks;
import dev.inkboard.core.web.ApiException;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonDirectory;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.person.PersonRef;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;
import java.util.List;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** Persons in the core: JPA on the real schema, validation, markers, deletion hooks in one transaction. */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class PersonComponentTest extends ComponentTestBase {

    @Inject
    private PersonService persons;

    @Inject
    private PersonDirectory directory;

    @Inject
    private FixtureHooks.Failing failingHook;

    @Inject
    private Jdbc jdbc;

    @Inject
    private RenderService render;

    @Inject
    private TargetService targets;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM core_person");
        jdbc.update("DELETE FROM fixture_item WHERE id >= 1000");
        FixtureHooks.calls().clear();
        failingHook.failNextTime(false);
    }

    private static JsonObject json(String text) {
        return Json.createReader(new StringReader(text)).readObject();
    }

    private Person create(String json) {
        return persons.create(PersonData.merge(null, json(json)));
    }

    @Test
    void createSuggestsDistinctMarkersAndShortLabels() {
        Person anna = create("{\"name\":\"Anna\"}");
        Person ben = create("{\"name\":\"Ben Müller\",\"shortLabel\":\"BM\"}");
        Person oezlem = create("{\"name\":\"Özlem\"}");

        assertThat(anna.shortLabel()).isEqualTo("AN");
        assertThat(oezlem.shortLabel()).isEqualTo("ÖZ");
        assertThat(anna.marker()).isEqualTo(new PersonMarker(3, PersonMarker.Style.SOLID));
        assertThat(ben.marker().distinctFrom(anna.marker())).isTrue();
        assertThat(oezlem.marker().distinctFrom(anna.marker()) && oezlem.marker().distinctFrom(ben.marker())).isTrue();
        assertThat(directory.persons()).extracting(Person::name).containsExactly("Anna", "Ben Müller", "Özlem");
        assertThat(directory.exists(PersonRef.SHARED)).isTrue();
        assertThat(directory.exists(PersonRef.of(anna.id()))).isTrue();
        assertThat(directory.exists(PersonRef.of(anna.id() + 1000))).isFalse();
    }

    @Test
    void invalidPersonsAreRejected() {
        create("{\"name\":\"Anna\",\"marker\":{\"tone\":3,\"style\":\"solid\"}}");

        assertThatThrownBy(() -> create("{\"name\":\"Bea\",\"marker\":{\"tone\":3,\"style\":\"solid\"}}"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.details()).anyMatch(
                        d -> d.startsWith("marker: already used by Anna")));
        assertThatThrownBy(() -> create("{\"name\":\"Bea\",\"marker\":{\"tone\":4,\"style\":\"solid\"}}"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.details()).anyMatch(
                        d -> d.startsWith("marker.tone:")));
        assertThatThrownBy(() -> create("{\"name\":\"Bea\",\"shortLabel\":\"ABCD\"}"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.details()).anyMatch(
                        d -> d.startsWith("shortLabel:")));
        assertThatThrownBy(() -> create("{\"name\":\"Zeile\\nzwei\"}")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> create("{\"name\":\"\\u202Eevil\"}")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> create("{\"name\":\"   \"}")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> create("{\"name\":\"X\",\"marker\":{\"tone\":15,\"style\":\"dotted\"}}"))
                .isInstanceOf(ApiException.class);
        assertThat(persons.persons()).hasSize(1);
    }

    @Test
    void updateAndReorder() {
        Person anna = create("{\"name\":\"Anna\"}");
        Person ben = create("{\"name\":\"Ben\"}");

        Person renamed = persons.update(anna.id(), PersonData.merge(anna, json("{\"name\":\"Anna-Lena\","
                + "\"active\":false}")));
        List<Person> reordered = persons.reorder(List.of(ben.id(), anna.id()));

        assertThat(renamed.name()).isEqualTo("Anna-Lena");
        assertThat(renamed.active()).isFalse();
        assertThat(renamed.shortLabel()).isEqualTo("AN");
        assertThat(reordered).extracting(Person::id).containsExactly(ben.id(), anna.id());
        assertThatThrownBy(() -> persons.reorder(List.of(ben.id()))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> persons.person(99_999)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.status()).isEqualTo(404));
    }

    @Test
    void deleteCallsEveryHookInModuleOrderInsideTheTransaction() {
        Person anna = create("{\"name\":\"Anna\"}");

        assertThat(persons.usage(anna.id())).singleElement()
                .satisfies(usage -> assertThat(usage.count()).isEqualTo(2));
        persons.delete(anna.id(), PersonDeletionPolicy.DELETE_ITEMS);

        assertThat(FixtureHooks.calls()).containsExactly("fixture:" + anna.id() + ":delete",
                "zfailing:" + anna.id() + ":delete");
        assertThat(persons.find(anna.id())).isEmpty();
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM fixture_item WHERE id = ?", row -> row.getInt(1),
                1000 + (int) anna.id())).contains(1);
    }

    @Test
    void aFailingHookRollsTheWholeDeletionBack() {
        Person anna = create("{\"name\":\"Anna\"}");
        failingHook.failNextTime(true);

        assertThatThrownBy(() -> persons.delete(anna.id(), PersonDeletionPolicy.MOVE_TO_SHARED))
                .hasStackTraceContaining("hook failed");

        assertThat(persons.find(anna.id())).isPresent();
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM fixture_item WHERE id = ?", row -> row.getInt(1),
                1000 + (int) anna.id())).as("the first hook's write is rolled back").contains(0);
    }

    @Test
    void theRenderContextKnowsThePersons() {
        Person anna = create("{\"name\":\"Anna\"}");
        String targetId = targets.createTarget(dev.inkboard.core.target.TargetData.defaults("Küche"), "v1:token")
                .getId();

        var ctx = render.context(targets.target(targetId), java.time.Clock.systemUTC());

        assertThat(ctx.person(anna.id())).contains(anna);
        assertThat(ctx.person(PersonRef.SHARED)).isEmpty();
        targets.deleteTarget(targetId);
    }
}
