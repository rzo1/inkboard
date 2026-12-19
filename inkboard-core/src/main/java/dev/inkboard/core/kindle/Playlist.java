package dev.inkboard.core.kindle;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

/**
 * Decides which page of a target's playlist is shown next. Pure logic.
 *
 * <p>The cursor of a target is the page shown last (by id) plus the position it had then. The id
 * keeps the cursor stable when pages are reordered; the position is the fallback when that page
 * was deleted or disabled in the meantime.
 */
public final class Playlist {

    /** What the device asked for. */
    public enum Action {
        /** {@code action=next}: the page after the one shown last. */
        NEXT,
        /** {@code action=prev}: the page before the one shown last. */
        PREVIOUS,
        /** No (or an unknown) action: rotate, i.e. the same as next. */
        ROTATE;

        /** Never fails: anything that is not {@code next} or {@code prev} (any case) means rotate. */
        public static Action parse(String value) {
            if (value == null) {
                return ROTATE;
            }
            return switch (value.strip().toLowerCase(Locale.ROOT)) {
                case "next" -> NEXT;
                case "prev", "previous" -> PREVIOUS;
                default -> ROTATE;
            };
        }
    }

    private Playlist() {
    }

    /**
     * A playlist entry: a page with its enabled flag, time windows, date range and exclusive flag.
     *
     * @param windows    empty = always eligible (when enabled and inside the date range)
     * @param validFrom  first local date (target's zone) the page may be shown on, or {@code null}
     * @param validUntil last local date (inclusive) the page may be shown on, or {@code null}
     * @param exclusive  while this page is eligible, only eligible exclusive pages rotate
     */
    public record Entry(String pageId, boolean enabled, List<PageWindow> windows, LocalDate validFrom,
            LocalDate validUntil, boolean exclusive) {

        /** Longest date range in days (both ends included): a year, leap day included. */
        public static final int MAX_RANGE_DAYS = 366;

        public Entry {
            windows = List.copyOf(windows);
            if (validFrom != null && validUntil != null) {
                if (validFrom.isAfter(validUntil)) {
                    throw new IllegalArgumentException("validFrom must not be after validUntil");
                }
                if (ChronoUnit.DAYS.between(validFrom, validUntil) + 1 > MAX_RANGE_DAYS) {
                    throw new IllegalArgumentException("the date range is longer than " + MAX_RANGE_DAYS + " days");
                }
            }
        }

        /** An entry without date range, not exclusive. */
        public Entry(String pageId, boolean enabled, List<PageWindow> windows) {
            this(pageId, enabled, windows, null, null, false);
        }

        /** True if the local date lies in the date range (an open end is unbounded). */
        public boolean onDate(LocalDate date) {
            return (validFrom == null || !date.isBefore(validFrom)) && (validUntil == null || !date.isAfter(validUntil));
        }

        /** The date range lies entirely before {@code today} (shown as "expired" in the editor, never deleted). */
        public boolean expired(LocalDate today) {
            return validUntil != null && validUntil.isBefore(today);
        }

        /**
         * Enabled, inside the date range (by the local date of this wall time) and without windows or with at
         * least one window active at this local wall time.
         */
        public boolean eligibleAt(LocalDateTime local) {
            return enabled && onDate(local.toLocalDate())
                    && (windows.isEmpty() || windows.stream().anyMatch(window -> window.activeAt(local)));
        }

        /** Can serve as the P1 fallback at this date: enabled, without windows, inside the date range. */
        boolean fallbackOn(LocalDate date) {
            return enabled && windows.isEmpty() && onDate(date);
        }
    }

    /**
     * The page to show.
     *
     * @param pageId         the page, or {@code null}: the built-in "no active page" page
     * @param cursorPosition its index among the eligible entries (the cursor's fallback position)
     */
    public record Choice(String pageId, int cursorPosition) {
    }

    /**
     * What a target can show at one local wall time (the editor's "what shows when" check).
     *
     * @param pageIds  the pages the cursor rotates over, in playlist order: the eligible ones, or the
     *                 P1 fallback (one page), or empty for the built-in page
     * @param fallback nothing was eligible: {@code pageIds} is the P1 fallback or the built-in page
     * @param builtin  the built-in "no active page" page is shown
     * @param exclusive at least one eligible page is exclusive: {@code pageIds} are only the eligible exclusive pages
     */
    public record Eligibility(List<String> pageIds, boolean fallback, boolean builtin, boolean exclusive) {

        public Eligibility {
            pageIds = List.copyOf(pageIds);
        }

        public Eligibility(List<String> pageIds, boolean fallback, boolean builtin) {
            this(pageIds, fallback, builtin, false);
        }
    }

    /**
     * The entries the cursor rotates over at {@code local}: the eligible ones; if at least one of them is
     * exclusive, only the eligible exclusive ones.
     */
    public static List<Entry> rotating(List<Entry> entries, LocalDateTime local) {
        List<Entry> eligible = entries.stream().filter(entry -> entry.eligibleAt(local)).toList();
        if (eligible.stream().anyMatch(Entry::exclusive)) {
            return eligible.stream().filter(Entry::exclusive).toList();
        }
        return eligible;
    }

    /** The pages that can be shown at {@code local}, with the same rules as {@link #choose}. */
    public static Eligibility eligible(List<Entry> entries, LocalDateTime local) {
        List<Entry> rotating = rotating(entries, local);
        if (!rotating.isEmpty()) {
            return new Eligibility(rotating.stream().map(Entry::pageId).toList(), false, false,
                    rotating.getFirst().exclusive());
        }
        return entries.stream().filter(entry -> entry.fallbackOn(local.toLocalDate())).findFirst()
                .map(entry -> new Eligibility(List.of(entry.pageId()), true, false))
                .orElse(new Eligibility(List.of(), true, true));
    }

    /**
     * Binding rule P1: the cursor moves over the entries eligible at {@code local} (the target's wall
     * time); if at least one eligible entry is exclusive, only the eligible exclusive entries. If none is
     * eligible, the first enabled entry without windows (inside its date range) is shown; if there is none
     * either (no pages, all disabled, all outside their windows or date ranges), the built-in page. (Such an
     * entry is always eligible, so the first fallback cannot pick anything the cursor would not; it is kept
     * so the code reads like the rule. A page outside its date range is never shown, not even as fallback.)
     */
    public static Choice choose(List<Entry> entries, LocalDateTime local, String lastPageId, int lastPosition,
            Action action) {
        List<String> eligible = rotating(entries, local).stream().map(Entry::pageId).toList();
        int index = advance(eligible, lastPageId, lastPosition, action);
        if (index >= 0) {
            return new Choice(eligible.get(index), index);
        }
        return entries.stream().filter(entry -> entry.fallbackOn(local.toLocalDate())).findFirst()
                .map(entry -> new Choice(entry.pageId(), 0))
                .orElse(new Choice(null, 0));
    }

    /**
     * @param pageIds      the pages that may be shown now, in playlist order
     * @param lastPageId   id of the page shown last, or {@code null} if none was shown yet
     * @param lastPosition index that page had when it was shown
     * @return index into {@code pageIds} of the page to show, or -1 if the playlist is empty
     */
    public static int advance(List<String> pageIds, String lastPageId, int lastPosition, Action action) {
        int size = pageIds.size();
        if (size == 0) {
            return -1;
        }
        boolean backwards = action == Action.PREVIOUS;
        if (lastPageId == null) {
            return backwards ? size - 1 : 0;
        }
        int current = pageIds.indexOf(lastPageId);
        if (current >= 0) {
            return Math.floorMod(current + (backwards ? -1 : 1), size);
        }
        // the page shown last is gone: its successor now sits at its old position
        int position = Math.max(0, lastPosition);
        return backwards ? Math.floorMod(Math.min(position, size) - 1, size) : (position >= size ? 0 : position);
    }
}
