package dev.inkboard.spi;

/**
 * A functional module of Inkboard (core, calendar, weather, mealplan, ...).
 *
 * <p>Implementations are CDI beans. The core discovers them, together with all {@link WidgetType}
 * beans, through a CDI extension when the application is deployed and checks them: duplicate ids
 * or a migration location that does not exist make the deployment fail.
 *
 * <p>A new module is a new Maven module (a jar in {@code WEB-INF/lib} with a {@code beans.xml})
 * that contains:
 * <ul>
 *   <li>one {@code InkboardModule} bean,</li>
 *   <li>its SQL migrations,</li>
 *   <li>its widgets as beans of type {@link WidgetType} whose ids start with
 *       {@code "<module id>."},</li>
 *   <li>its Jakarta REST resources: plain {@code @Path} classes, found by the container's scanning
 *       and served under {@code /api}. Paths should start with {@code /admin/<module id>}.
 *       Everything under {@code /api} except the public Kindle endpoint requires a logged-in
 *       admin, so a module does not protect its resources itself. Errors are answered by throwing a
 *       {@code WebApplicationException} whose response has a JSON body {@code {code, message}} and a
 *       status below 500; the core passes such responses through unchanged.</li>
 * </ul>
 * The core does not need to change.
 */
public interface InkboardModule {

    /**
     * Stable, unique module id, for example {@code "calendar"}.
     * Must satisfy {@link ModuleIds#isValid(String)}: the id becomes part of the name of
     * the module's Flyway schema history table and the prefix of its widget type ids.
     */
    String id();

    /**
     * Flyway classpath location of this module's SQL migrations, by convention
     * {@code db/migration/<id>} ({@link ModuleIds#defaultMigrationLocation(String)}), or
     * {@code null} if the module has no migrations. A location that is named here must exist on
     * the classpath, otherwise the deployment fails.
     */
    String migrationLocation();
}
