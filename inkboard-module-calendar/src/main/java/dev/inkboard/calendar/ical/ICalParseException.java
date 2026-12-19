package dev.inkboard.calendar.ical;

/** The text is not an iCalendar document at all (for example an HTML login page). */
public final class ICalParseException extends Exception {

    private static final long serialVersionUID = 1L;

    public ICalParseException(String message) {
        super(message);
    }

    public ICalParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
