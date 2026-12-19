package dev.inkboard.core.testsupport;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.PersonDeletionHook;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonUsage;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Person deletion hooks of the test module "fixture": one that records the calls and writes a row in
 * the deleting transaction, one that fails on demand (to prove the rollback).
 */
public final class FixtureHooks {

    /** Calls of all fixture hooks, in order: "<module>:<personId>:<policy>". */
    private static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());

    private FixtureHooks() {
    }

    public static List<String> calls() {
        return CALLS;
    }

    @ApplicationScoped
    public static class Recording implements PersonDeletionHook {

        @Inject
        private Jdbc jdbc;

        @Override
        public String moduleId() {
            return "fixture";
        }

        @Override
        public List<PersonUsage> usage(long personId) {
            return List.of(new PersonUsage("fixture", LocalizedText.same("items"), 2, LocalizedText.same("go")));
        }

        @Override
        public void onPersonDeleted(long personId, PersonDeletionPolicy policy) {
            CALLS.add("fixture:" + personId + ":" + policy.wireName());
            jdbc.update("INSERT INTO fixture_item (id, name) VALUES (?, ?)", 1000 + (int) personId, "hook");
        }
    }

    @ApplicationScoped
    public static class Failing implements PersonDeletionHook {

        private volatile boolean fail;

        public void failNextTime(boolean value) {
            fail = value;
        }

        @Override
        public String moduleId() {
            return "zfailing";
        }

        @Override
        public void onPersonDeleted(long personId, PersonDeletionPolicy policy) {
            CALLS.add("zfailing:" + personId + ":" + policy.wireName());
            if (fail) {
                throw new IllegalStateException("hook failed");
            }
        }
    }
}
