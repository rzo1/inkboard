package dev.inkboard.spi.person;

import java.util.List;
import java.util.Optional;

/**
 * Read access to the persons of the household. Implemented by the core; modules inject it, for
 * example to check that an owner id they are given exists. Widgets use
 * {@code RenderContext.person(...)} instead, which holds the persons of the render.
 */
public interface PersonDirectory {

    /** All persons, active and inactive, by sort order, then name. */
    List<Person> persons();

    /** The person with this id, if it exists. */
    Optional<Person> find(long id);

    /** {@link PersonRef#SHARED} always exists; a person reference exists if the person does. */
    default boolean exists(PersonRef ref) {
        return ref.isShared() || find(ref.id()).isPresent();
    }
}
