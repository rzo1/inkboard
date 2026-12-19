package dev.inkboard.core.target;

import dev.inkboard.core.kindle.PageWindow;
import dev.inkboard.core.kindle.Playlist;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a target's playlist entries (pages in playlist order with their windows, date range and exclusive flag)
 * with a given entity manager: shared by {@link TargetService} and the refresh schedule, which must not depend on
 * each other's beans.
 */
public final class PlaylistStore {

    private PlaylistStore() {
    }

    /** The playlist entries of a target, in page order. */
    public static List<Playlist.Entry> entries(EntityManager em, String targetId) {
        Map<String, List<PageWindow>> windows = windows(em, targetId);
        return em.createQuery("SELECT p FROM PageEntity p WHERE p.targetId = :target ORDER BY p.position, p.id",
                        PageEntity.class)
                .setParameter("target", targetId)
                .getResultList().stream()
                .map(page -> new Playlist.Entry(page.getId(), page.isEnabled(),
                        windows.getOrDefault(page.getId(), List.of()), page.getValidFrom(), page.getValidUntil(),
                        page.isExclusive()))
                .toList();
    }

    /** The time windows of all pages of a target, by page id, in their order. */
    static Map<String, List<PageWindow>> windows(EntityManager em, String targetId) {
        Map<String, List<PageWindow>> result = new HashMap<>();
        em.createQuery("SELECT w FROM PageWindowEntity w WHERE w.pageId IN"
                        + " (SELECT p.id FROM PageEntity p WHERE p.targetId = :target) ORDER BY w.position",
                        PageWindowEntity.class)
                .setParameter("target", targetId)
                .getResultList()
                .forEach(window -> result.computeIfAbsent(window.getPageId(), key -> new ArrayList<>())
                        .add(window.toWindow()));
        return result;
    }
}
