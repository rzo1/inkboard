package dev.inkboard.app.gallery;

import static dev.inkboard.app.gallery.ModuleGalleryRender.w;

import dev.inkboard.app.gallery.ModuleGalleryRender.Shot;
import dev.inkboard.app.gallery.ModuleGalleryRender.Variant;
import dev.inkboard.calendar.widget.TodayWidget;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.transit.demo.TransitDemoData;
import dev.inkboard.transit.widget.DeparturesWidget;
import java.util.ArrayList;
import java.util.List;

/**
 * Gallery shots of the transit module: the owner's Lauffen (Neckar) morning (MEX12/MEX18 towards Heilbronn for
 * Anna, towards Stuttgart for Ben, bus 664 for the household) at Monday 07 Dec 2026 06:32, with a delay, a
 * cancellation and a platform change; outside the windows; stale data; provider down.
 */
final class TransitShots {

    private TransitShots() {
    }

    static List<Shot> shots() {
        List<Shot> shots = new ArrayList<>();
        for (String locale : List.of("de-DE", "en-GB")) {
            String lang = locale.substring(0, 2);
            shots.add(new Shot("Transit", "transit-morning-" + lang, "Morning boards, large style: Anna to "
                    + "Heilbronn (MEX12 +3, MEX18 platform changed 2 → 1, inverted), Ben to Stuttgart (MEX12 cancelled, "
                    + "struck through; MEX18 +5), bus 664 for the household (house); 'leave in' = departure − walking "
                    + "time − now; NVBW attribution", locale, 0, Variant.NORMAL, List.of(
                            w(ClockWidget.ID, 0, 0, 12, 3, "{}"),
                            w(DeparturesWidget.ID, 0, 3, 12, 13, "{\"style\":\"large\"}")),
                    TransitDemoData.MORNING));
        }
        shots.add(new Shot("Transit", "transit-morning-page-de", "Morning page: today's events next to compact "
                + "boards of both persons, Ben's board alone below", "de-DE", 0, Variant.NORMAL, List.of(
                        w(ClockWidget.ID, 0, 0, 12, 3, "{}"),
                        w(TodayWidget.ID, 0, 3, 5, 7, "{}"),
                        w(DeparturesWidget.ID, 5, 3, 7, 7, "{\"commutes\":[\"1\",\"3\"]}"),
                        w(DeparturesWidget.ID, 0, 10, 12, 6, "{\"persons\":[\"2\"],\"includeShared\":false}")),
                TransitDemoData.MORNING));
        shots.add(new Shot("Transit", "transit-outside-de", "10:00, outside all windows: nothing is fetched; "
                + "compact 'nächste: …' lines (Ben's lunch window 12:30 is next)", "de-DE", 0, Variant.NORMAL,
                List.of(w(ClockWidget.ID, 0, 0, 12, 3, "{}"), w(DeparturesWidget.ID, 0, 3, 12, 4, "{}")),
                TransitDemoData.LATE_MORNING));
        shots.add(new Shot("Transit", "transit-stale-de", "The provider has failed for 25 min: last known "
                + "departures with the widget's stale marker ('Stand 06:07') and the footer's marker", "de-DE", 0,
                Variant.TRANSIT_STALE, List.of(w(ClockWidget.ID, 0, 0, 12, 3, "{}"),
                        w(DeparturesWidget.ID, 0, 3, 12, 13, "{}")), TransitDemoData.MORNING));
        shots.add(new Shot("Transit", "transit-down-en", "Provider down and nothing cached: error box per board "
                + "instead of a broken widget", "en-GB", 0, Variant.TRANSIT_DOWN, List.of(
                        w(ClockWidget.ID, 0, 0, 12, 3, "{}"),
                        w(DeparturesWidget.ID, 0, 3, 12, 13, "{\"commutes\":[\"1\",\"2\"]}")),
                TransitDemoData.MORNING));
        shots.add(new Shot("Transit", "transit-landscape-de", "Landscape: compact boards of all commutes",
                "de-DE", 90, Variant.NORMAL, List.of(w(ClockWidget.ID, 0, 0, 12, 2, "{}"),
                        w(DeparturesWidget.ID, 0, 2, 12, 7, "{}")), TransitDemoData.MORNING));
        return shots;
    }
}
