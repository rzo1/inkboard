package dev.inkboard.spi.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Walks the cause chain of an exception; safe against cycles (a cause that points back into the chain). */
public final class Causes {

    /** The longest chain walked; real chains are a handful of wrappers. */
    static final int MAX_DEPTH = 64;

    private Causes() {
    }

    /** {@code e} and its causes, outermost first, each at most once; empty for {@code null}. */
    public static List<Throwable> chain(Throwable e) {
        List<Throwable> chain = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = e; cause != null && chain.size() < MAX_DEPTH && seen.add(cause);
                cause = cause.getCause()) {
            chain.add(cause);
        }
        return chain;
    }

    /** The outermost exception of {@code type} in the cause chain of {@code e} (incl. {@code e}). */
    public static <T extends Throwable> Optional<T> find(Throwable e, Class<T> type) {
        for (Throwable cause : chain(e)) {
            if (type.isInstance(cause)) {
                return Optional.of(type.cast(cause));
            }
        }
        return Optional.empty();
    }

    /** Whether the cause chain of {@code e} (incl. {@code e}) contains an exception of one of {@code types}. */
    @SafeVarargs
    public static boolean has(Throwable e, Class<? extends Throwable>... types) {
        for (Throwable cause : chain(e)) {
            for (Class<? extends Throwable> type : types) {
                if (type.isInstance(cause)) {
                    return true;
                }
            }
        }
        return false;
    }
}
