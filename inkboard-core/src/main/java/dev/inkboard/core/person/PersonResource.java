package dev.inkboard.core.person;

import dev.inkboard.core.web.ApiException;
import dev.inkboard.core.web.Responses;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.person.PersonUsage;
import dev.inkboard.spi.web.JsonRequests;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Admin API of the household's persons (shape {@code Person} of the frontend API contract; ids are
 * strings on the wire).
 *
 * <pre>
 * GET    /api/admin/persons                    Person[] by sort order, inactive ones included
 * POST   /api/admin/persons                    {name, shortLabel?, marker?: {tone, style}, sortOrder?, active?} -> 201 Person
 * PUT    /api/admin/persons/order              {personIds: [...]} -> Person[]
 * GET    /api/admin/persons/{id}               Person
 * PUT    /api/admin/persons/{id}               only the given properties -> Person
 * GET    /api/admin/persons/{id}/usage         {person, usage: [{module, what, count, whenDeleted}]}
 * DELETE /api/admin/persons/{id}?items=shared|delete   204; modules move (default) or delete the person's items
 * GET    /api/admin/persons/markers/suggestion  {tone, style}: a marker distinct from all persons' markers
 * GET    /api/admin/persons/markers            [{tone, style, takenBy: id|null}]: the fixed marker set in suggestion order
 * </pre>
 */
@Path("/admin/persons")
public class PersonResource {

    @Inject
    private PersonService persons;

    @GET
    public Response list() {
        return Responses.json(array(persons.persons()));
    }

    @POST
    @Consumes("application/json")
    public Response create(byte[] body) {
        Person person = persons.create(PersonData.merge(null, JsonRequests.object(body)));
        return Responses.json(201, json(person).build());
    }

    @PUT
    @Path("/order")
    @Consumes("application/json")
    public Response order(byte[] body) {
        JsonValue value = JsonRequests.object(body).get("personIds");
        if (!(value instanceof JsonArray array) || array.size() > PersonService.MAX_PERSONS) {
            throw ApiException.invalid("personIds: must be an array of person ids");
        }
        List<Long> ids = new ArrayList<>();
        for (JsonValue element : array) {
            ids.add(idOf(element).orElseThrow(() -> ApiException.invalid("personIds: must be an array of person ids")));
        }
        return Responses.json(array(persons.reorder(ids)));
    }

    @GET
    @Path("/markers/suggestion")
    public Response suggestion() {
        Optional<PersonMarker> marker = PersonMarker.suggest(persons.persons().stream().map(Person::marker).toList());
        if (marker.isEmpty()) {
            throw new ApiException(409, "limit_reached", "Every distinguishable marker is taken");
        }
        return Responses.json(marker(marker.get()));
    }

    @GET
    @Path("/markers")
    public Response markers() {
        java.util.Map<PersonMarker, Long> taken = new java.util.HashMap<>();
        persons.persons().forEach(person -> taken.put(person.marker(), person.id()));
        jakarta.json.JsonArrayBuilder array = Json.createArrayBuilder();
        for (PersonMarker marker : PersonMarker.all()) {
            JsonObjectBuilder entry = marker(marker);
            Long owner = taken.get(marker);
            if (owner == null) {
                entry.addNull("takenBy");
            } else {
                entry.add("takenBy", Long.toString(owner));
            }
            array.add(entry);
        }
        return Responses.json(array.build());
    }

    @GET
    @Path("/{id}")
    public Response get(@PathParam("id") String id) {
        return Responses.json(json(persons.person(id(id))));
    }

    @PUT
    @Path("/{id}")
    @Consumes("application/json")
    public Response update(@PathParam("id") String id, byte[] body) {
        long personId = id(id);
        Person current = persons.person(personId);
        return Responses.json(json(persons.update(personId, PersonData.merge(current, JsonRequests.object(body)))));
    }

    @GET
    @Path("/{id}/usage")
    public Response usage(@PathParam("id") String id) {
        long personId = id(id);
        Person person = persons.person(personId);
        JsonArrayBuilder usage = Json.createArrayBuilder();
        for (PersonUsage entry : persons.usage(personId)) {
            usage.add(Json.createObjectBuilder()
                    .add("module", entry.moduleId())
                    .add("what", entry.what().toJson())
                    .add("count", entry.count())
                    .add("whenDeleted", entry.whenDeleted().toJson()));
        }
        return Responses.json(Json.createObjectBuilder().add("person", json(person)).add("usage", usage));
    }

    @DELETE
    @Path("/{id}")
    public Response delete(@PathParam("id") String id, @QueryParam("items") String items) {
        PersonDeletionPolicy policy = items == null || items.isBlank() ? PersonDeletionPolicy.MOVE_TO_SHARED
                : PersonDeletionPolicy.parse(items)
                        .orElseThrow(() -> ApiException.invalid("items: must be shared or delete"));
        persons.delete(id(id), policy);
        return Responses.noContent();
    }

    // ---- JSON ----------------------------------------------------------------------------

    static JsonArray array(List<Person> list) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        list.forEach(person -> array.add(json(person)));
        return array.build();
    }

    /** {@code {id, name, shortLabel, marker: {tone, style}, sortOrder, active}}. */
    static JsonObjectBuilder json(Person person) {
        return Json.createObjectBuilder()
                .add("id", Long.toString(person.id()))
                .add("name", person.name())
                .add("shortLabel", person.shortLabel())
                .add("marker", marker(person.marker()))
                .add("sortOrder", person.sortOrder())
                .add("active", person.active());
    }

    private static JsonObjectBuilder marker(PersonMarker marker) {
        return Json.createObjectBuilder().add("tone", marker.tone()).add("style", marker.style().wireName());
    }

    /** A path id; anything that is not a valid person id is "not found". */
    private static long id(String text) {
        return PersonRef.parseId(text).map(PersonRef::id).orElseThrow(() -> ApiException.notFound("Person"));
    }

    /** A person id in JSON: the contract's string form, a plain number is accepted too. */
    private static Optional<Long> idOf(JsonValue value) {
        if (value instanceof JsonString text) {
            return PersonRef.parseId(text.getString()).map(PersonRef::id);
        }
        if (value instanceof JsonNumber number && number.isIntegral()) {
            long id = number.longValue();
            return id > 0 ? Optional.of(id) : Optional.empty();
        }
        return Optional.empty();
    }
}
