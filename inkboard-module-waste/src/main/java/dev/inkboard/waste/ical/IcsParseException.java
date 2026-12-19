package dev.inkboard.waste.ical;

/** The text is no iCalendar document at all. The message never contains the feed URL. */
public final class IcsParseException extends Exception {

    private static final long serialVersionUID = 1L;

    public IcsParseException(String message) {
        super(message);
    }
}
