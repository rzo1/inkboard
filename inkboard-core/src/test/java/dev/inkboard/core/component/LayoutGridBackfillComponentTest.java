package dev.inkboard.core.component;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.render.GridGeometry;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.LayoutGridBackfill;
import dev.inkboard.core.target.PageEntity;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.TestClock;
import jakarta.inject.Inject;
import jakarta.json.Json;
import java.sql.Connection;
import java.sql.PreparedStatement;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Pages from before Flyway core V5 have no grid stamp ({@code layout_grid} NULL, see {@code LayoutGridMigrationTest}).
 * The startup backfill gives them their target's current grid (their layouts were valid for it), per target, and is
 * idempotent.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class LayoutGridBackfillComponentTest extends ComponentTestBase {

    @Inject
    private TargetService targets;

    @Inject
    private LayoutGridBackfill backfill;

    @Test
    void pagesWithoutAGridStampGetTheirTargetsCurrentGrid() throws Exception {
        TestClock.reset();
        String portrait = targets.createTarget(TargetData.defaults("Hoch"), "x").getId();
        String landscape = targets.createTarget(TargetData.defaults("Quer"), "x").getId();
        // turned before the upgrade: its pages were moved into the landscape grid then
        targets.updateTarget(landscape, TargetData.merge(TargetData.of(targets.target(landscape)),
                Json.createObjectBuilder().add("rotation", 90).build()));
        PageEntity a = targets.createPage(portrait, "A", null);
        PageEntity b = targets.createPage(landscape, "B", null);
        PageEntity stamped = targets.createPage(portrait, "Neu", null);
        // the state after the V5 migration: no stamp for the pages saved before
        try (Connection connection = database().dataSource().getConnection();
                PreparedStatement update = connection.prepareStatement(
                        "UPDATE core_page SET layout_grid = NULL WHERE id IN (?, ?)")) {
            update.setString(1, a.getId());
            update.setString(2, b.getId());
            assertThat(update.executeUpdate()).isEqualTo(2);
        }
        assertThat(targets.page(portrait, a.getId()).getLayoutGrid()).isNull();

        backfill.onStartup();

        assertThat(targets.page(portrait, a.getId()).getLayoutGrid()).isEqualTo(grid(portrait)).isEqualTo("12x16");
        assertThat(targets.page(landscape, b.getId()).getLayoutGrid()).isEqualTo(grid(landscape))
                .isNotEqualTo(grid(portrait));
        assertThat(targets.page(portrait, stamped.getId()).getLayoutGrid()).isEqualTo(grid(portrait));
        assertThat(targets.backfillLayoutGrids()).as("idempotent").isZero();
    }

    private String grid(String targetId) {
        GridGeometry grid = RenderService.layout(TargetData.of(targets.target(targetId))).grid();
        return TargetService.gridKey(grid);
    }
}
