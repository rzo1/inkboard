package dev.inkboard.core.target;

import dev.inkboard.core.CoreModule;
import dev.inkboard.core.kindle.PageWindow;
import dev.inkboard.core.kindle.Playlist;
import dev.inkboard.core.web.ApiException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Database access to targets, their pages and the widget instances on them (JPA). Every method
 * runs in a container transaction: it is applied completely or not at all.
 *
 * <p>Input is expected to be validated already ({@link TargetData}, {@link WidgetValidator});
 * what does not exist is reported as 404 {@link ApiException}.
 */
@ApplicationScoped
@Transactional
public class TargetService {

    public static final int MAX_TARGETS = 50;
    public static final int MAX_PAGES_PER_TARGET = 50;
    public static final int MAX_WIDGETS_PER_PAGE = 50;

    /**
     * Result of a device fetching its image.
     *
     * @param target       the target after the visit was recorded
     * @param previousSeen when the device was seen before this visit, or {@code null}
     * @param page         the page to show, or {@code null} if the playlist is empty
     * @param widgets      the widgets of that page
     */
    public record Visit(TargetEntity target, Long previousSeen, PageEntity page, List<WidgetData> widgets) {
    }

    @Inject
    private dev.inkboard.core.kindle.ScheduleGenerator schedules;

    @Inject
    private dev.inkboard.core.module.ModuleRegistry registry;

    @PersistenceContext(unitName = CoreModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private Clock clock;

    // ---- targets -------------------------------------------------------------------------

    public List<TargetEntity> targets() {
        return em.createQuery("SELECT t FROM TargetEntity t ORDER BY t.name, t.id", TargetEntity.class)
                .getResultList();
    }

    public Optional<TargetEntity> findTarget(String id) {
        return isId(id) ? Optional.ofNullable(em.find(TargetEntity.class, id)) : Optional.empty();
    }

    public TargetEntity target(String id) {
        return findTarget(id).orElseThrow(() -> ApiException.notFound("Target"));
    }

    public TargetEntity createTarget(TargetData data, String encryptedToken) {
        long count = em.createQuery("SELECT COUNT(t) FROM TargetEntity t", Long.class).getSingleResult();
        if (count >= MAX_TARGETS) {
            throw new ApiException(409, "limit_reached", "At most " + MAX_TARGETS + " targets are supported");
        }
        TargetEntity entity = new TargetEntity(UUID.randomUUID().toString(), clock.millis());
        data.applyTo(entity);
        entity.setAccessTokenEncrypted(encryptedToken);
        em.persist(entity);
        return entity;
    }

    /**
     * A target after {@link #updateTarget}.
     *
     * @param adjustedPages the pages whose widget layout was changed for the new grid
     */
    public record UpdatedTarget(TargetEntity target, List<PageEntity> adjustedPages) {
    }

    /**
     * Updates a target. If its grid changes (rotation, size, footer), every page's widgets are
     * moved into the new grid in the same transaction: the layout of the old grid is remembered
     * ({@link LayoutMemory}); the geometry remembered for the new grid is restored for every widget
     * that still exists, widgets added since keep their place, and {@link LayoutFitter} resolves the
     * rest (remembered widgets first). So rotating 0 -> 90 -> 0 gives the
     * original layout back. The layout version of a moved page is incremented (an editor with the old
     * layout gets a 409); every page records the grid its layout version was made on
     * ({@code layout_grid}), so an editor opened on the old grid also gets a 409 for an unmoved page.
     * If a page cannot be fitted, nothing changes: 409 {@code conflict} with
     * {@code current.pages} (id and name).
     */
    public UpdatedTarget updateTarget(String id, TargetData data) {
        return updateTarget(id, current -> data);
    }

    /**
     * {@link #updateTarget(String, TargetData)} with the new data computed from the committed state
     * under the target row lock (a partial update such as a PUT with some fields must not overwrite a
     * concurrent change of the others with what it read before).
     */
    public UpdatedTarget updateTarget(String id, java.util.function.UnaryOperator<TargetData> change) {
        return updateTarget(id, null, change);
    }

    /**
     * {@link #updateTarget(String, java.util.function.UnaryOperator)} with an optimistic lock: if
     * {@code expectedVersion} is given and is not the committed settings version, nothing changes and
     * the call fails with 409 {@code conflict} (without {@code current}; the caller adds it). Every
     * successful update increments the version.
     */
    public UpdatedTarget updateTarget(String id, Integer expectedVersion,
            java.util.function.UnaryOperator<TargetData> change) {
        // target row lock before anything is read or changed (one flush could write the target and its pages in
        // any order; a target deleted meanwhile is 404)
        TargetEntity entity = lockedTarget(id);
        if (expectedVersion != null && expectedVersion != entity.getSettingsVersion()) {
            throw dev.inkboard.spi.web.ApiError.conflict("The device settings were changed in the meantime",
                    (jakarta.json.JsonValue) null);
        }
        entity.setSettingsVersion(entity.getSettingsVersion() + 1);
        dev.inkboard.core.render.GridGeometry oldGrid =
                dev.inkboard.core.render.RenderService.layout(TargetData.of(entity)).grid();
        TargetData data = change.apply(TargetData.of(entity));
        data.applyTo(entity);
        entity.setUpdatedMs(clock.millis());
        dev.inkboard.core.render.GridGeometry grid = dev.inkboard.core.render.RenderService.layout(data).grid();
        String oldKey = LayoutMemory.key(oldGrid.columns(), oldGrid.rows());
        String newKey = LayoutMemory.key(grid.columns(), grid.rows());
        jakarta.json.JsonArrayBuilder unfit = jakarta.json.Json.createArrayBuilder();
        boolean failed = false;
        List<PageEntity> adjusted = new ArrayList<>();
        for (PageEntity page : pages(id)) {
            List<WidgetData> widgets = widgets(page.getId());
            List<WidgetData> candidate = widgets;
            java.util.Set<String> pinned = java.util.Set.of();
            LayoutMemory memory = null;
            if (!oldKey.equals(newKey)) {
                memory = LayoutMemory.parse(page.getLayoutMemory());
                memory.remember(oldKey, widgets);
                Optional<List<WidgetData>> restored = memory.restore(newKey, widgets);
                if (restored.isPresent()) {
                    candidate = restored.get();
                    pinned = memory.remembered(newKey, widgets);
                }
            }
            Optional<List<WidgetData>> placed = LayoutFitter.fit(candidate, grid.columns(), grid.rows(),
                    type -> registry.widgetType(type).map(dev.inkboard.spi.WidgetType::minSize)
                            .orElse(new dev.inkboard.spi.GridSize(1, 1)), pinned);
            if (placed.isEmpty() && candidate != widgets) {
                // the remembered geometry cannot be completed: fit the current layout instead
                placed = LayoutFitter.fit(widgets, grid.columns(), grid.rows(),
                        type -> registry.widgetType(type).map(dev.inkboard.spi.WidgetType::minSize)
                                .orElse(new dev.inkboard.spi.GridSize(1, 1)));
            }
            if (placed.isEmpty()) {
                failed = true;
                unfit.add(jakarta.json.Json.createObjectBuilder().add("id", page.getId()).add("name", page.getName()));
                continue;
            }
            if (memory != null) {
                page.setLayoutMemory(memory.toJson());
            }
            if (!placed.get().equals(widgets)) {
                em.flush();
                em.createQuery("UPDATE PageEntity p SET p.layoutVersion = p.layoutVersion + 1 WHERE p.id = :id")
                        .setParameter("id", page.getId()).executeUpdate();
                em.refresh(page);
                replaceWidgets(page, placed.get());
                // the new version is a layout of the new grid
                page.setLayoutGrid(newKey);
                adjusted.add(page);
            }
            // an unmoved page keeps its version and its layout_grid stamp (the old grid): a save that does not say
            // which grid it was made on is a conflict until the page is saved on the new grid
        }
        if (failed) {
            throw ApiException.conflict("The widgets of some pages do not fit into the new grid",
                    jakarta.json.Json.createObjectBuilder().add("pages", unfit).build());
        }
        return new UpdatedTarget(entity, adjusted);
    }

    public TargetEntity replaceToken(String id, String encryptedToken) {
        TargetEntity entity = lockedTarget(id);
        entity.setAccessTokenEncrypted(encryptedToken);
        entity.setUpdatedMs(clock.millis());
        return entity;
    }

    /**
     * Deletes a target with its pages. Of two concurrent deletes the second one waits for the target
     * row lock and then answers 404 (the target is gone), never a failed commit.
     */
    public void deleteTarget(String id) {
        // target row first, then pages and widgets (same order as every page write)
        TargetEntity entity = lockedTarget(id);
        em.createQuery("DELETE FROM BatterySampleEntity b WHERE b.targetId = :target").setParameter("target", id)
                .executeUpdate();
        for (PageEntity page : pages(id)) {
            deleteWidgets(page.getId());
            em.remove(page);
        }
        // children first, explicitly flushed: the statement order must not depend on the provider
        em.flush();
        em.remove(entity);
    }

    // ---- pages ---------------------------------------------------------------------------

    /** The pages of a target in playlist order. */
    public List<PageEntity> pages(String targetId) {
        return em.createQuery("SELECT p FROM PageEntity p WHERE p.targetId = :target ORDER BY p.position, p.id",
                        PageEntity.class)
                .setParameter("target", targetId)
                .getResultList();
    }

    public PageEntity page(String targetId, String pageId) {
        PageEntity page = isId(pageId) ? em.find(PageEntity.class, pageId) : null;
        if (page == null || !page.getTargetId().equals(targetId)) {
            throw ApiException.notFound("Page");
        }
        return page;
    }

    /** Appends a page to the playlist of a target. */
    public PageEntity createPage(String targetId, String name, List<WidgetData> widgets) {
        return createPage(targetId, name, widgets, null);
    }

    /**
     * Appends a page; {@code widgets} were validated against {@code validatedGrid} ({@code null}: the
     * caller derived them from the target under this transaction). A rotation or resize committed
     * since the validation is a 409 {@code conflict} (checked under the target row lock).
     */
    public PageEntity createPage(String targetId, String name, List<WidgetData> widgets,
            dev.inkboard.core.render.GridGeometry validatedGrid) {
        TargetEntity target = lockedTarget(targetId);
        touchPlaylist(targetId);
        dev.inkboard.core.render.GridGeometry grid =
                dev.inkboard.core.render.RenderService.layout(TargetData.of(target)).grid();
        if (widgets != null && validatedGrid != null && !grid.equals(validatedGrid)) {
            throw new ApiException(409, "conflict", "The grid of the target was changed in the meantime");
        }
        List<PageEntity> existing = pages(targetId);
        if (existing.size() >= MAX_PAGES_PER_TARGET) {
            throw new ApiException(409, "limit_reached", "At most " + MAX_PAGES_PER_TARGET + " pages per target");
        }
        PageEntity page = new PageEntity(UUID.randomUUID().toString(), targetId, clock.millis());
        page.setName(name);
        page.setPosition(existing.isEmpty() ? 0 : existing.get(existing.size() - 1).getPosition() + 1);
        page.setLayoutGrid(gridKey(grid));
        em.persist(page);
        if (widgets != null) {
            replaceWidgets(page, widgets);
        }
        return page;
    }

    /**
     * Changes a page. {@code null} arguments leave that part as it is; a widget list replaces all
     * widgets of the page (widgets that keep their id are updated in place).
     */
    public PageEntity updatePage(String targetId, String pageId, String name, Boolean enabled,
            List<WidgetData> widgets) {
        // target row lock before any page read or write (same order as savePlaylist), then the committed page:
        // a concurrent playlist save is neither deadlocked nor overridden by a stale read of the page, and a page
        // deleted meanwhile is 404
        lockedTarget(targetId);
        PageEntity page = page(targetId, pageId);
        // the persistence context may already hold the page from before the lock
        em.refresh(page);
        if (name != null) {
            page.setName(name);
        }
        if (enabled != null && enabled != page.isEnabled()) {
            touchPlaylist(targetId);
            page.setEnabled(enabled);
        }
        if (widgets != null) {
            replaceWidgets(page, widgets);
        }
        page.setUpdatedMs(clock.millis());
        return page;
    }

    /**
     * Deletes a page. The target row lock comes first, the page is read after it: of two concurrent
     * deletes the second one answers 404 (the page is gone), never a failed commit.
     */
    public void deletePage(String targetId, String pageId) {
        lockedTarget(targetId);
        PageEntity page = page(targetId, pageId);
        touchPlaylist(targetId);
        deleteWidgets(page.getId());
        em.remove(page);
    }

    /**
     * Replaces the widget list of a page if nobody saved it since {@code expectedVersion} was read
     * (layout editor). The version check and increment is one conditional UPDATE, so of two
     * concurrent saves with the same version only one succeeds.
     *
     * @param validatedGrid the grid the widgets were validated against; checked again under the target
     *                      row lock, so a rotation or resize committed meanwhile is a conflict
     * @throws ApiException 409 {@code conflict} (without {@code current}; the caller adds it)
     */
    public PageEntity saveLayout(String targetId, String pageId, int expectedVersion, List<WidgetData> widgets,
            dev.inkboard.core.render.GridGeometry validatedGrid) {
        // target row first (a rotation regrids all pages of the target under that lock), then the page
        TargetEntity target = lockedTarget(targetId);
        PageEntity page = page(targetId, pageId);
        if (!dev.inkboard.core.render.RenderService.layout(TargetData.of(target)).grid().equals(validatedGrid)) {
            // the target was turned or resized after the widgets were validated: the editor holds an old grid
            throw new ApiException(409, "conflict", "The grid of the target was changed in the meantime");
        }
        int updated = em.createQuery("UPDATE PageEntity p SET p.layoutVersion = p.layoutVersion + 1,"
                        + " p.updatedMs = :now WHERE p.id = :id AND p.layoutVersion = :version")
                .setParameter("now", clock.millis())
                .setParameter("id", pageId)
                .setParameter("version", expectedVersion)
                .executeUpdate();
        if (updated != 1) {
            throw new ApiException(409, "conflict", "The layout was changed in the meantime");
        }
        em.refresh(page);
        page.setLayoutGrid(gridKey(validatedGrid));
        replaceWidgets(page, widgets);
        return page;
    }

    /**
     * Stamps pages from before Flyway core V5 ({@code layout_grid} NULL) with their target's current
     * grid: their layouts were valid for the target's grid when they were saved, and every geometry
     * change since then moved them into the current one. Per target under its row lock, one bulk
     * UPDATE (no entity that could be stale). Idempotent: run at every startup, a no-op once done.
     *
     * @return the number of pages stamped
     */
    public int backfillLayoutGrids() {
        List<String> targetIds = em.createQuery(
                "SELECT DISTINCT p.targetId FROM PageEntity p WHERE p.layoutGrid IS NULL", String.class)
                .getResultList();
        int stamped = 0;
        for (String targetId : targetIds) {
            if (!lockTarget(targetId)) {
                continue;
            }
            TargetEntity target = target(targetId);
            em.refresh(target);
            String key = gridKey(dev.inkboard.core.render.RenderService.layout(TargetData.of(target)).grid());
            stamped += em.createQuery("UPDATE PageEntity p SET p.layoutGrid = :grid"
                            + " WHERE p.targetId = :target AND p.layoutGrid IS NULL")
                    .setParameter("grid", key)
                    .setParameter("target", targetId)
                    .executeUpdate();
        }
        return stamped;
    }

    /** {@code "<columns>x<rows>"}: what an editor's layout depends on (see {@link PageEntity#getLayoutGrid}). */
    public static String gridKey(dev.inkboard.core.render.GridGeometry grid) {
        return LayoutMemory.key(grid.columns(), grid.rows());
    }

    /**
     * Sets the playlist order.
     *
     * @param pageIds every page id of the target exactly once
     * @throws ApiException 400 if the list is not a permutation of the target's pages
     */
    public List<PageEntity> orderPages(String targetId, List<String> pageIds) {
        lockedTarget(targetId);
        touchPlaylist(targetId);
        List<PageEntity> pages = pages(targetId);
        Map<String, PageEntity> byId = new HashMap<>();
        pages.forEach(page -> byId.put(page.getId(), page));
        if (pageIds.size() != pages.size() || !new HashSet<>(pageIds).equals(byId.keySet())) {
            throw ApiException.badRequest("validation_failed",
                    "pageIds must contain every page of the target exactly once");
        }
        for (int i = 0; i < pageIds.size(); i++) {
            byId.get(pageIds.get(i)).setPosition(i);
        }
        em.flush();
        return pages(targetId);
    }

    // ---- widgets -------------------------------------------------------------------------

    /** The widgets of a page in their stored order. */
    public List<WidgetData> widgets(String pageId) {
        return widgetEntities(pageId).stream().map(WidgetData::of).toList();
    }

    public WidgetData widget(String targetId, String pageId, String widgetId) {
        page(targetId, pageId);
        WidgetEntity widget = isId(widgetId) ? em.find(WidgetEntity.class, widgetId) : null;
        if (widget == null || !widget.getPageId().equals(pageId)) {
            throw ApiException.notFound("Widget");
        }
        return WidgetData.of(widget);
    }

    private List<WidgetEntity> widgetEntities(String pageId) {
        return em.createQuery("SELECT w FROM WidgetEntity w WHERE w.pageId = :page ORDER BY w.position, w.id",
                        WidgetEntity.class)
                .setParameter("page", pageId)
                .getResultList();
    }

    private void replaceWidgets(PageEntity page, List<WidgetData> widgets) {
        if (widgets.size() > MAX_WIDGETS_PER_PAGE) {
            throw new ApiException(400, "validation_failed", "At most " + MAX_WIDGETS_PER_PAGE + " widgets per page");
        }
        Map<String, WidgetEntity> existing = new HashMap<>();
        widgetEntities(page.getId()).forEach(widget -> existing.put(widget.getId(), widget));
        List<String> kept = new ArrayList<>();
        int position = 0;
        for (WidgetData data : widgets) {
            WidgetEntity entity = data.id() == null ? null : existing.get(data.id());
            if (entity != null && kept.contains(entity.getId())) {
                throw ApiException.badRequest("validation_failed", "Widget id " + data.id() + " is used twice");
            }
            boolean fresh = entity == null;
            if (fresh) {
                // an unknown id (for example of another page) is never taken over
                entity = new WidgetEntity(UUID.randomUUID().toString(), page.getId());
            }
            entity.setType(data.type());
            entity.setX(data.x());
            entity.setY(data.y());
            entity.setW(data.w());
            entity.setH(data.h());
            entity.setConfig(data.config());
            entity.setPosition(position++);
            if (fresh) {
                em.persist(entity);
            }
            kept.add(entity.getId());
        }
        existing.values().stream().filter(widget -> !kept.contains(widget.getId())).forEach(em::remove);
        em.flush();
    }

    private void deleteWidgets(String pageId) {
        widgetEntities(pageId).forEach(em::remove);
        em.flush();
    }

    // ---- device visits -------------------------------------------------------------------

    /**
     * Records that the device fetched an image (last seen, telemetry, battery history) and moves
     * the playlist cursor, all in one transaction.
     *
     * @param telemetry what the device reported; values it did not report (or reported as garbage)
     *                  keep their stored value
     */
    public Visit recordVisit(String targetId, Telemetry telemetry, Playlist.Action action) {
        return recordVisit(targetId, telemetry, action, clock.instant());
    }

    /** @param instant the one instant of this request (also used for rendering) */
    public Visit recordVisit(String targetId, Telemetry telemetry, Playlist.Action action, java.time.Instant instant) {
        // target row lock first, before the telemetry writes (the battery sample's FK check would otherwise take a
        // key-share lock ahead of it and deadlock with a target delete); 0 rows: deleted meanwhile
        if (!lockTarget(targetId)) {
            throw ApiException.notFound("Target");
        }
        TargetEntity target = target(targetId);
        em.refresh(target);
        Long previousSeen = target.getLastSeenMs();
        long now = instant.toEpochMilli();
        // "now" was taken before the per-target lock: a later request may have stored a later time already
        target.setLastSeenMs(previousSeen == null ? now : Math.max(previousSeen, now));
        storeTelemetry(target, telemetry, now);
        rememberSchedule(target, instant);
        List<PageEntity> pages = pages(targetId);
        List<Playlist.Entry> entries = entries(targetId);
        LocalDateTime local = LocalDateTime.ofInstant(instant,
                TargetData.zoneOrDefault(target.getTimezone()));
        Playlist.Choice choice = Playlist.choose(entries, local, target.getCursorPageId(),
                target.getCursorPosition(), action);
        if (choice.pageId() == null) {
            return new Visit(target, previousSeen, null, List.of());
        }
        PageEntity page = pages.stream().filter(candidate -> candidate.getId().equals(choice.pageId()))
                .findFirst().orElseThrow();
        target.setCursorPageId(page.getId());
        target.setCursorPosition(choice.cursorPosition());
        return new Visit(target, previousSeen, page, widgets(page.getId()));
    }

    /** The time windows of all pages of a target, by page id, in their order. */
    Map<String, List<PageWindow>> windows(String targetId) {
        return PlaylistStore.windows(em, targetId);
    }

    /** Replaces the time windows of a page (the editor saves the whole playlist, {@link #savePlaylist}). */
    public void replaceWindows(String targetId, String pageId, List<PageWindow> windows) {
        lockedTarget(targetId);
        page(targetId, pageId);
        touchPlaylist(targetId);
        em.createQuery("DELETE FROM PageWindowEntity w WHERE w.pageId = :page").setParameter("page", pageId)
                .executeUpdate();
        for (int i = 0; i < windows.size(); i++) {
            em.persist(new PageWindowEntity(UUID.randomUUID().toString(), pageId, i, windows.get(i)));
        }
        em.flush();
    }

    // ---- playlist -------------------------------------------------------------------------

    /**
     * The playlist of a target: one entry per page in page order.
     *
     * @param version optimistic lock of the playlist editor
     */
    public record PlaylistState(int version, List<Playlist.Entry> entries) {
    }

    public PlaylistState playlist(String targetId) {
        TargetEntity target = target(targetId);
        return new PlaylistState(target.getPlaylistVersion(), entries(targetId));
    }

    /** The playlist entries of a target, in page order. */
    public List<Playlist.Entry> entries(String targetId) {
        return PlaylistStore.entries(em, targetId);
    }

    /**
     * Saves the whole playlist if nobody changed it since {@code expectedVersion} was read: the order
     * of the entries becomes the page order, plus each page's enabled flag, date range, exclusive flag and time
     * windows (with their refresh intervals). The
     * version check and increment is one conditional UPDATE of the target row, which also serializes
     * this save with page changes of the same target (they increment the version first).
     *
     * @throws ApiException 409 {@code conflict} (without {@code current}; the caller adds it), 400 if
     *                      the entries are not exactly the pages of the target
     */
    public PlaylistState savePlaylist(String targetId, int expectedVersion, List<Playlist.Entry> entries) {
        // 404 for a target deleted meanwhile (not a version conflict)
        lockedTarget(targetId);
        int updated = em.createQuery("UPDATE TargetEntity t SET t.playlistVersion = t.playlistVersion + 1"
                        + " WHERE t.id = :id AND t.playlistVersion = :version")
                .setParameter("id", targetId)
                .setParameter("version", expectedVersion)
                .executeUpdate();
        if (updated != 1) {
            throw ApiException.conflict("The playlist was changed in the meantime", (jakarta.json.JsonValue) null);
        }
        List<PageEntity> pages = pages(targetId);
        Map<String, PageEntity> byId = new HashMap<>();
        pages.forEach(page -> byId.put(page.getId(), page));
        List<String> ids = entries.stream().map(Playlist.Entry::pageId).toList();
        if (ids.size() != pages.size() || !new HashSet<>(ids).equals(byId.keySet())) {
            throw new ApiException(400, "validation_failed", "The playlist is not valid",
                    List.of("entries: must contain every page of the target exactly once"));
        }
        em.createQuery("DELETE FROM PageWindowEntity w WHERE w.pageId IN"
                        + " (SELECT p.id FROM PageEntity p WHERE p.targetId = :target)")
                .setParameter("target", targetId)
                .executeUpdate();
        long now = clock.millis();
        for (int i = 0; i < entries.size(); i++) {
            Playlist.Entry entry = entries.get(i);
            PageEntity page = byId.get(entry.pageId());
            boolean rules = page.setPlaylistRules(entry.validFrom(), entry.validUntil(), entry.exclusive());
            if (rules || page.getPosition() != i || page.isEnabled() != entry.enabled()) {
                page.setPosition(i);
                page.setEnabled(entry.enabled());
                page.setUpdatedMs(now);
            }
            for (int j = 0; j < entry.windows().size(); j++) {
                em.persist(new PageWindowEntity(UUID.randomUUID().toString(), page.getId(), j,
                        entry.windows().get(j)));
            }
        }
        em.flush();
        return new PlaylistState(expectedVersion + 1, entries(targetId));
    }

    /**
     * Takes the target row lock without changing the playlist version. Lock order everywhere: the
     * target row first, then its pages, windows and widgets. So this must be the first write of a
     * method, before any page entity is changed (it does not flush, and nothing may be pending: a
     * provider flush before the query would write page rows ahead of the target row).
     */
    private void lockPlaylist(String targetId) {
        lockTarget(targetId);
    }

    /**
     * The target row lock first, then the committed target: every mutator starts here, so of two
     * concurrent changes the second one sees the first one's result (a deleted target is 404).
     */
    private TargetEntity lockedTarget(String targetId) {
        if (!isId(targetId) || !lockTarget(targetId)) {
            throw ApiException.notFound("Target");
        }
        TargetEntity target = target(targetId);
        em.refresh(target);
        return target;
    }

    /** {@link #lockPlaylist}; {@code false} if the target does not exist (any more). */
    private boolean lockTarget(String targetId) {
        return em.createQuery("UPDATE TargetEntity t SET t.playlistVersion = t.playlistVersion WHERE t.id = :id")
                .setParameter("id", targetId)
                .executeUpdate() == 1;
    }

    /**
     * Increments the playlist version of a target: any change of its pages invalidates a playlist an
     * editor still holds. Called before the page writes of a method (or after {@link #lockPlaylist}),
     * so the target row lock comes first.
     */
    private void touchPlaylist(String targetId) {
        em.flush();
        em.createQuery("UPDATE TargetEntity t SET t.playlistVersion = t.playlistVersion + 1 WHERE t.id = :id")
                .setParameter("id", targetId)
                .executeUpdate();
    }

    private void storeTelemetry(TargetEntity target, Telemetry telemetry, long now) {
        if (telemetry.battery() != null) {
            target.setLastBattery(telemetry.battery());
        }
        if (telemetry.charging() != null) {
            target.setLastCharging(telemetry.charging());
        }
        if (telemetry.wifi() != null) {
            target.setLastWifi(telemetry.wifi());
        }
        if (telemetry.firmware() != null) {
            target.setLastFirmware(telemetry.firmware());
        }
        if (telemetry.model() != null) {
            target.setLastModel(telemetry.model());
        }
        if (telemetry.uptimeSeconds() != null) {
            target.setLastUptimeSeconds(telemetry.uptimeSeconds());
        }
        if (telemetry.script() != null) {
            target.setLastScript(telemetry.script());
        }
        if (telemetry.temperature() != null) {
            target.setLastTemperature(telemetry.temperature());
        }
        if (telemetry.storageMiB() != null) {
            target.setLastStorageMiB(telemetry.storageMiB());
        }
        if (telemetry.memoryMiB() != null) {
            target.setLastMemoryMiB(telemetry.memoryMiB());
        }
        if (telemetry.scheduled() != null) {
            target.setLastScheduled(telemetry.scheduled());
        }
        if (telemetry.lastResult() != null) {
            target.setLastResult(telemetry.lastResult());
        }
        // every visit keeps the history at its 7 days, also when the device stops reporting the battery
        purgeBatteryHistory(target.getId(), now);
        if (telemetry.battery() == null) {
            return;
        }
        // battery history: at most one sample per interval, older samples are purged
        long latest = em.createQuery("SELECT COALESCE(MAX(b.sampledMs), 0) FROM BatterySampleEntity b"
                        + " WHERE b.targetId = :target", Long.class)
                .setParameter("target", target.getId())
                .getSingleResult();
        if (latest == 0 || now - latest >= TelemetryPolicy.SAMPLE_INTERVAL.toMillis() || latest > now) {
            em.persist(new BatterySampleEntity(UUID.randomUUID().toString(), target.getId(), now,
                    telemetry.battery(), telemetry.charging()));
        }
    }

    /** Deletes the battery samples of a target that are older than {@link TelemetryPolicy#HISTORY}. */
    public int purgeBatteryHistory(String targetId, long nowMs) {
        return em.createQuery("DELETE FROM BatterySampleEntity b WHERE b.targetId = :target AND b.sampledMs < :limit")
                .setParameter("target", targetId)
                .setParameter("limit", nowMs - TelemetryPolicy.HISTORY.toMillis())
                .executeUpdate();
    }

    /** The battery history of a target of the last {@link TelemetryPolicy#HISTORY}, oldest first. */
    public List<BatterySampleEntity> batteryHistory(String targetId) {
        return em.createQuery("SELECT b FROM BatterySampleEntity b WHERE b.targetId = :target"
                        + " AND b.sampledMs >= :limit ORDER BY b.sampledMs", BatterySampleEntity.class)
                .setParameter("target", targetId)
                .setParameter("limit", clock.millis() - TelemetryPolicy.HISTORY.toMillis())
                .getResultList();
    }

    /** The status of a target now. */
    public TargetStatus status(TargetEntity target) {
        java.time.Instant lastSeen = target.getLastSeenMs() == null ? null
                : java.time.Instant.ofEpochMilli(target.getLastSeenMs());
        java.time.Instant expectedAt = expectedWakeUp(target, lastSeen);
        java.time.Instant now = clock.instant();
        java.time.Duration hint = java.time.Duration.ofSeconds(Math.max(1, target.getRefreshSeconds()));
        TargetStatus status;
        if (expectedAt != null) {
            // the regular interval: the gap to the expected wake-up, but not more than the refresh hint (a gap over
            // the quiet hours must not stretch "offline" to four nights)
            java.time.Duration gap = java.time.Duration.between(lastSeen, expectedAt);
            java.time.Duration regular = gap.compareTo(hint) < 0 ? gap : hint;
            status = TargetStatus.ofScheduled(lastSeen, expectedAt, regular, target.getLastBattery(),
                    target.getLastCharging(), target.getLastScript(), now);
        } else {
            status = TargetStatus.of(lastSeen, hint, quietShift(target, lastSeen), target.getLastBattery(),
                    target.getLastCharging(), target.getLastScript(), now);
        }
        return status.withResolutionMismatch("size".equals(target.getLastResult()));
    }

    /**
     * A device without the schedule wrapper ({@code sched=0}) is expected after the refresh hint; if that falls into
     * the target's quiet hours, at their end instead (the generated fallback schedule has no wake-ups in them). The
     * returned duration is how much later than {@code lastSeen + hint} that is; zero without quiet hours.
     */
    static java.time.Duration quietShift(TargetEntity target, java.time.Instant lastSeen) {
        QuietHours quiet = target.getQuietHours();
        if (quiet == null || lastSeen == null) {
            return java.time.Duration.ZERO;
        }
        java.time.ZoneId zone = TargetData.zoneOrDefault(target.getTimezone());
        java.time.Instant plain = lastSeen.plusSeconds(Math.max(1, target.getRefreshSeconds()));
        java.time.LocalDateTime local = plain.atZone(zone).toLocalDateTime();
        if (!quiet.contains(local.toLocalTime())) {
            return java.time.Duration.ZERO;
        }
        java.time.LocalDateTime end = local.toLocalDate().atTime(quiet.endMinute() / 60, quiet.endMinute() % 60);
        if (!end.isAfter(local)) {
            end = end.plusDays(1);
        }
        java.time.Instant endInstant = end.atZone(zone).toInstant();
        return endInstant.isAfter(plain) ? java.time.Duration.between(plain, endInstant) : java.time.Duration.ZERO;
    }

    /**
     * The device evaluates its schedule at the start of a cycle, before it fetches; the schedule it
     * follows after this fetch is therefore the one sent with the <em>previous</em> image. Its next
     * match after this fetch is stored as the expected wake-up; then the schedule sent now is stored
     * for the next visit. On the first visit (nothing sent before) the current schedule is used.
     */
    private void rememberSchedule(TargetEntity target, java.time.Instant now) {
        dev.inkboard.core.kindle.CronSchedule current = schedules.schedule(target, now);
        dev.inkboard.core.kindle.CronSchedule followed = current;
        if (target.getLastSchedule() != null && dev.inkboard.core.kindle.CronSchedule.deviceAccepts(target.getLastSchedule())) {
            followed = dev.inkboard.core.kindle.CronSchedule.device(target.getLastSchedule());
        }
        java.time.Instant next = followed.next(now, TargetData.zoneOrDefault(target.getTimezone()));
        target.setExpectedWakeMs(next == null ? null : next.toEpochMilli());
        target.setLastSchedule(current.header());
    }

    /**
     * When the next device request is expected (status page): with {@code sched=1} the stored wake-up of the
     * schedule the device follows, otherwise last seen plus the refresh hint (moved to the end of the quiet hours if
     * it falls into them); {@code null} if never seen.
     */
    public java.time.Instant expectedContact(TargetEntity target) {
        java.time.Instant lastSeen = target.getLastSeenMs() == null ? null
                : java.time.Instant.ofEpochMilli(target.getLastSeenMs());
        if (lastSeen == null) {
            return null;
        }
        java.time.Instant scheduled = expectedWakeUp(target, lastSeen);
        return scheduled != null ? scheduled
                : lastSeen.plusSeconds(Math.max(1, target.getRefreshSeconds())).plus(quietShift(target, lastSeen));
    }

    /**
     * With {@code sched=1}: the device's next wake-up after its last fetch, as stored at that fetch
     * ({@link #rememberSchedule}); with {@code sched=0} the next match of its fallback expression
     * ({@link #fallbackWakeUp}); otherwise (no {@code sched} reported) {@code null}, and the refresh hint applies.
     */
    java.time.Instant expectedWakeUp(TargetEntity target, java.time.Instant lastSeen) {
        if (lastSeen == null) {
            return null;
        }
        if (Boolean.FALSE.equals(target.getLastScheduled())) {
            return fallbackWakeUp(target, lastSeen);
        }
        if (!Boolean.TRUE.equals(target.getLastScheduled()) || target.getExpectedWakeMs() == null) {
            return null;
        }
        return java.time.Instant.ofEpochMilli(target.getExpectedWakeMs());
    }

    /**
     * With {@code sched=0} (Inkboard's script without the next-wakeup wrapper): the device wakes by its single
     * fallback expression ({@code REFRESH_SCHEDULE}, {@link dev.inkboard.core.kindle.RefreshHintSchedule#fallbackExpression}),
     * which leaves out every baseline wake-up outside its hour group (with quiet hours that do not end on a full
     * period, e.g. the end-of-quiet-hours minute). Its next match after the last fetch is when the device comes
     * again; "last seen plus hint, shifted out of the quiet hours" guessed wrong there and showed such a device
     * OFFLINE at night. {@code null} if the expression cannot be evaluated (then the hint applies).
     */
    static java.time.Instant fallbackWakeUp(TargetEntity target, java.time.Instant lastSeen) {
        try {
            dev.inkboard.core.kindle.CronSchedule fallback = dev.inkboard.core.kindle.CronSchedule.device(
                    dev.inkboard.core.kindle.RefreshHintSchedule.fallbackExpression(target));
            return fallback.next(lastSeen, TargetData.zoneOrDefault(target.getTimezone()));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Ids are UUIDs; anything else cannot exist and is not sent to the database. */
    static boolean isId(String id) {
        if (id == null || id.length() != 36) {
            return false;
        }
        try {
            return UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
