package dev.inkboard.transit.schedule;

import dev.inkboard.spi.schedule.PlacedWidget;
import dev.inkboard.spi.schedule.RefreshWindow;
import dev.inkboard.spi.schedule.RefreshWindowSource;
import dev.inkboard.transit.TransitModule;
import dev.inkboard.transit.commute.DisplayWindow;
import dev.inkboard.transit.config.CommuteRecord;
import dev.inkboard.transit.config.CommuteService;
import dev.inkboard.transit.widget.DeparturesWidget;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.JsonObject;
import java.time.DayOfWeek;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The transit module's refresh windows: for every commute shown by a {@code transit.departures} widget of the
 * target, its display windows extended by the commute's lead time, refreshing every {@code refreshMinutes}.
 */
@ApplicationScoped
public class TransitRefreshWindows implements RefreshWindowSource {

    private static final Logger LOG = LogManager.getLogger(TransitRefreshWindows.class);

    @Inject
    private CommuteService commutes;


    @Override
    public String moduleId() {
        return TransitModule.ID;
    }

    @Override
    public List<RefreshWindow> refreshWindows(List<PlacedWidget> widgets, ZoneId zone) {
        List<JsonObject> configs = widgets.stream().filter(w -> DeparturesWidget.ID.equals(w.typeId()))
                .map(PlacedWidget::config).toList();
        if (configs.isEmpty()) {
            return List.of();
        }
        List<CommuteRecord> all = commutes.commutes();
        Map<Long, CommuteRecord> shown = new LinkedHashMap<>();
        for (JsonObject config : configs) {
            for (CommuteRecord commute : DeparturesWidget.select(all, config)) {
                shown.putIfAbsent(commute.id(), commute);
            }
        }
        List<RefreshWindow> result = new ArrayList<>();
        for (CommuteRecord commute : shown.values()) {
            result.addAll(windows(commute));
        }
        return result;
    }

    /** The commute's windows plus lead time, as refresh windows (the lead time may begin the previous day). */
    public static List<RefreshWindow> windows(CommuteRecord commute) {
        List<RefreshWindow> result = new ArrayList<>();
        int interval = commute.refreshMinutes();
        int lead = commute.leadMinutes();
        for (DisplayWindow window : commute.windows()) {
            try {
                Set<DayOfWeek> days = window.days();
                int start = window.startMinute();
                result.add(new RefreshWindow(days, start, window.endMinute(), interval));
                if (lead <= 0) {
                    continue;
                }
                if (start - lead >= 0) {
                    result.add(new RefreshWindow(days, start - lead, start, interval));
                } else {
                    result.add(new RefreshWindow(previous(days), RefreshWindow.MINUTES_PER_DAY + start - lead,
                            RefreshWindow.MINUTES_PER_DAY, interval));
                    if (start > 0) {
                        result.add(new RefreshWindow(days, 0, start, interval));
                    }
                }
            } catch (IllegalArgumentException e) {
                LOG.debug("Window of commute {} skipped for the refresh schedule: {}", commute.id(), e.getMessage());
            }
        }
        return result;
    }

    private static Set<DayOfWeek> previous(Set<DayOfWeek> days) {
        Set<DayOfWeek> result = EnumSet.noneOf(DayOfWeek.class);
        days.forEach(day -> result.add(day.minus(1)));
        return result;
    }
}
