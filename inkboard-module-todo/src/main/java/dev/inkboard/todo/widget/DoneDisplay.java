package dev.inkboard.todo.widget;

/** How the todo widget treats checked-off items. */
public enum DoneDisplay {
    /** Done items are not shown. */
    HIDE,
    /** Items done within the last {@code recentDoneHours} are shown struck through, after the open ones. */
    SHOW_RECENT
}
