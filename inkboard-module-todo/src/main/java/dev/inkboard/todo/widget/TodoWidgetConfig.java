package dev.inkboard.todo.widget;

import dev.inkboard.todo.domain.DueStatus;
import dev.inkboard.todo.domain.PersonRef;
import java.util.Set;

/**
 * Configuration of the todo widget (from the widget instance's config JSON; the person list is a
 * multi-person field of the M2 {@code ConfigSchema}).
 *
 * @param persons         owners to show; may contain {@link PersonRef#SHARED}; empty = everybody. A
 *                        deleted person simply matches nothing, so the widget keeps working.
 * @param maxItems        maximum rows, 1..100
 * @param doneDisplay     hide done items or show recently done ones struck through
 * @param recentDoneHours with {@link DoneDisplay#SHOW_RECENT}: how far back, 1..336 h
 * @param upcomingDays    days after today classified as upcoming, 0..60
 */
public record TodoWidgetConfig(
        Set<PersonRef> persons,
        int maxItems,
        DoneDisplay doneDisplay,
        int recentDoneHours,
        int upcomingDays) {

    public static final int DEFAULT_MAX_ITEMS = 8;
    public static final int DEFAULT_RECENT_DONE_HOURS = 24;

    public static final TodoWidgetConfig DEFAULT = new TodoWidgetConfig(Set.of(), DEFAULT_MAX_ITEMS,
            DoneDisplay.HIDE, DEFAULT_RECENT_DONE_HOURS, DueStatus.DEFAULT_UPCOMING_DAYS);

    public TodoWidgetConfig {
        persons = persons == null ? Set.of() : Set.copyOf(persons);
        doneDisplay = doneDisplay == null ? DoneDisplay.HIDE : doneDisplay;
        if (maxItems < 1 || maxItems > 100) {
            throw new IllegalArgumentException("maxItems must be 1..100: " + maxItems);
        }
        if (recentDoneHours < 1 || recentDoneHours > 336) {
            throw new IllegalArgumentException("recentDoneHours must be 1..336: " + recentDoneHours);
        }
        if (upcomingDays < 0 || upcomingDays > 60) {
            throw new IllegalArgumentException("upcomingDays must be 0..60: " + upcomingDays);
        }
    }

    public boolean allPersons() {
        return persons.isEmpty();
    }

    public boolean includes(PersonRef owner) {
        return persons.isEmpty() || persons.contains(owner);
    }

    public TodoWidgetConfig withPersons(Set<PersonRef> value) {
        return new TodoWidgetConfig(value, maxItems, doneDisplay, recentDoneHours, upcomingDays);
    }

    public TodoWidgetConfig withMaxItems(int value) {
        return new TodoWidgetConfig(persons, value, doneDisplay, recentDoneHours, upcomingDays);
    }

    public TodoWidgetConfig withDoneDisplay(DoneDisplay value) {
        return new TodoWidgetConfig(persons, maxItems, value, recentDoneHours, upcomingDays);
    }

    public TodoWidgetConfig withRecentDoneHours(int value) {
        return new TodoWidgetConfig(persons, maxItems, doneDisplay, value, upcomingDays);
    }

    public TodoWidgetConfig withUpcomingDays(int value) {
        return new TodoWidgetConfig(persons, maxItems, doneDisplay, recentDoneHours, value);
    }
}
