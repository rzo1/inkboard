package dev.inkboard.todo.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;
import java.util.List;

/**
 * Admin API of the TODO module under {@code /api/admin/todos}, behind the core's admin session and
 * CSRF check. Only the HTTP mapping; paths, shapes and rules are in {@link TodoApi}.
 */
@Path("/admin/todos")
public class TodoResource {

    private static final String JSON = "application/json;charset=UTF-8";

    @Inject
    private TodoApi api;

    @GET
    public Response list(@QueryParam("person") List<String> persons, @QueryParam("status") String status) {
        return response(api.list(persons, status));
    }

    @GET
    @Path("/lists")
    public Response lists(@QueryParam("status") String status) {
        return response(api.lists(status));
    }

    @POST
    @Consumes("application/json")
    public Response create(byte[] body) {
        return response(api.create(body));
    }

    @GET
    @Path("/{id}")
    public Response get(@PathParam("id") String id) {
        return response(api.get(id));
    }

    @PUT
    @Path("/{id}")
    @Consumes("application/json")
    public Response update(@PathParam("id") String id, @HeaderParam("If-Match") String ifMatch, byte[] body) {
        return response(api.update(id, ifMatch, body));
    }

    @PUT
    @Path("/{id}/done")
    @Consumes("application/json")
    public Response done(@PathParam("id") String id, @HeaderParam("If-Match") String ifMatch, byte[] body) {
        return response(api.done(id, ifMatch, body));
    }

    @PUT
    @Path("/{id}/position")
    @Consumes("application/json")
    public Response position(@PathParam("id") String id, @HeaderParam("If-Match") String ifMatch, byte[] body) {
        return response(api.position(id, ifMatch, body));
    }

    @DELETE
    @Path("/{id}")
    public Response delete(@PathParam("id") String id, @HeaderParam("If-Match") String ifMatch,
            @QueryParam("version") String version) {
        return response(api.delete(id, ifMatch, version));
    }

    private static Response response(TodoApi.Result result) {
        Response.ResponseBuilder response = Response.status(result.status()).header("Cache-Control", "no-store");
        if (result.json() != null) {
            response.entity(result.json()).type(JSON);
        }
        if (result.etag() != null) {
            response.header("ETag", result.etag());
        }
        return response.build();
    }
}
