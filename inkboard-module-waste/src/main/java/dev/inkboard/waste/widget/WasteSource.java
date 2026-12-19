package dev.inkboard.waste.widget;

import java.time.LocalDate;

/**
 * Where the widget reads its data: the database in production ({@link DbWasteSource}), fixed demo data in the
 * gallery and in render tests. Never touches the network.
 */
public interface WasteSource {

    /** Data for the days {@code [from, to]} (inclusive). */
    WasteData read(LocalDate from, LocalDate to);
}
