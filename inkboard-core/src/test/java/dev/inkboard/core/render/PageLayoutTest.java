package dev.inkboard.core.render;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.render.FooterSettings.Corner;
import java.awt.Rectangle;
import org.junit.jupiter.api.Test;

class PageLayoutTest {

    @Test
    void thePaperwhiteGridHasTwelveColumnsAndSixteenRowsWithoutFooter() {
        PageLayout layout = PageLayout.of(1072, 1448, FooterSettings.OFF);

        assertThat(layout.footer()).isNull();
        assertThat(layout.grid().columns()).isEqualTo(12);
        assertThat(layout.grid().rows()).isEqualTo(16);
        assertThat(layout.cell(0, 0, 12, 16)).isEqualTo(new Rectangle(0, 0, 1072, 1448));
    }

    /** G1/G2/G3 with the exact numbers the layout editor uses (1072 x 1448, footer on). */
    @Test
    void theFooterReservesAFullWidthBandAtTheBottomByDefault() {
        PageLayout layout = PageLayout.of(1072, 1448, FooterSettings.DEFAULT);

        assertThat(layout.footer()).isEqualTo(new Rectangle(0, 1412, 1072, 36));
        assertThat(layout.content()).isEqualTo(new Rectangle(0, 0, 1072, 1412));
        assertThat(layout.grid().rows()).as("round(12 * 1412 / 1072) = round(15.81)").isEqualTo(16);
        GridGeometry grid = layout.grid();
        int[] columns = new int[13];
        for (int i = 0; i <= 12; i++) {
            columns[i] = grid.columnBoundary(i);
        }
        assertThat(columns).containsExactly(0, 89, 178, 268, 357, 446, 536, 625, 714, 804, 893, 982, 1072);
        int[] rows = new int[17];
        for (int j = 0; j <= 16; j++) {
            rows[j] = grid.rowBoundary(j);
        }
        assertThat(rows).containsExactly(0, 88, 176, 264, 353, 441, 529, 617, 706, 794, 882, 970, 1059, 1147,
                1235, 1323, 1412);
        assertThat(layout.cell(0, 0, 12, 16)).isEqualTo(new Rectangle(0, 0, 1072, 1412));
        assertThat(layout.cell(3, 15, 3, 1)).isEqualTo(new Rectangle(268, 1323, 268, 89));
    }

    @Test
    void aFooterAtTheTopMovesTheContentDown() {
        PageLayout layout = PageLayout.of(1072, 1448, new FooterSettings(true, Corner.TOP_LEFT, false));

        assertThat(layout.footer()).isEqualTo(new Rectangle(0, 0, 1072, 36));
        assertThat(layout.content()).isEqualTo(new Rectangle(0, 36, 1072, 1412));
        assertThat(layout.cell(0, 0, 1, 1)).isEqualTo(new Rectangle(0, 36, 89, 88));
        assertThat(layout.cell(0, 15, 12, 1)).isEqualTo(new Rectangle(0, 36 + 1323, 1072, 89));
        assertThat(PageLayout.of(1072, 1448, new FooterSettings(true, Corner.TOP_RIGHT, false)).content().y)
                .isEqualTo(36);
        assertThat(PageLayout.of(1072, 1448, new FooterSettings(true, Corner.BOTTOM_LEFT, false)).content().y)
                .isZero();
    }

    @Test
    void withoutFooterTheContentIsTheWholeCanvas() {
        PageLayout portrait = PageLayout.of(1072, 1448, FooterSettings.OFF);
        PageLayout landscape = PageLayout.of(1448, 1072, FooterSettings.OFF);

        assertThat(portrait.content()).isEqualTo(new Rectangle(0, 0, 1072, 1448));
        assertThat(portrait.grid().rows()).isEqualTo(16);
        assertThat(portrait.cell(0, 1, 1, 1)).isEqualTo(new Rectangle(0, 90, 89, 91));
        assertThat(landscape.grid().rows()).as("round(8.88)").isEqualTo(9);
        assertThat(landscape.cell(0, 8, 12, 1)).isEqualTo(new Rectangle(0, 952, 1448, 120));
    }

    @Test
    void cellsTileTheGridWithoutGapsOrOverlaps() {
        GridGeometry grid = new GridGeometry(1072, 1412);

        int expectedLeft = 0;
        for (int x = 0; x < 12; x++) {
            Rectangle cell = grid.bounds(x, 0, 1, 1);
            assertThat(cell.x).isEqualTo(expectedLeft);
            expectedLeft = cell.x + cell.width;
        }
        assertThat(expectedLeft).isEqualTo(1072);
        int expectedTop = 0;
        for (int y = 0; y < grid.rows(); y++) {
            Rectangle cell = grid.bounds(0, y, 1, 1);
            assertThat(cell.y).isEqualTo(expectedTop);
            expectedTop = cell.y + cell.height;
        }
        assertThat(expectedTop).isEqualTo(1412);
        assertThat(grid.contains(0, 0, 12, grid.rows())).isTrue();
        assertThat(grid.contains(11, 0, 2, 1)).isFalse();
        assertThat(grid.contains(0, grid.rows(), 1, 1)).isFalse();
        assertThat(grid.contains(-1, 0, 1, 1)).isFalse();
    }

    @Test
    void landscapeTargetsGetALandscapeCanvasAndNineRows() {
        PageLayout layout = PageLayout.ofDevice(1072, 1448, 90, FooterSettings.DEFAULT);

        assertThat(layout.canvasWidth()).isEqualTo(1448);
        assertThat(layout.canvasHeight()).isEqualTo(1072);
        assertThat(layout.footer()).as("round(1072 * 0.025) = 27").isEqualTo(new Rectangle(0, 1045, 1448, 27));
        assertThat(layout.grid().rows()).as("round(12 * 1045 / 1448) = round(8.66)").isEqualTo(9);
        assertThat(layout.cell(0, 8, 12, 1)).isEqualTo(new Rectangle(0, 928, 1448, 117));
        assertThat(layout.cell(1, 0, 1, 1)).isEqualTo(new Rectangle(120, 0, 121, 116));
    }

    @Test
    void rowsRoundHalfUp() {
        assertThat(GridGeometry.rowsFor(1072, 1448)).isEqualTo(16);
        assertThat(GridGeometry.rowsFor(1072, 1412)).isEqualTo(16);
        assertThat(GridGeometry.rowsFor(1448, 1045)).isEqualTo(9);
        assertThat(GridGeometry.rowsFor(600, 800)).isEqualTo(16);
        assertThat(GridGeometry.rowsFor(8, 5)).as("7.5 rounds up like Math.round").isEqualTo(8);
        assertThat(GridGeometry.rowsFor(1000, 10)).isEqualTo(1);
    }

    @Test
    void theFooterBandIsTwoAndAHalfPercentOfTheHeightButAtLeast24Pixels() {
        assertThat(PageLayout.footerHeight(1448)).isEqualTo(36);
        assertThat(PageLayout.footerHeight(1072)).isEqualTo(27);
        assertThat(PageLayout.footerHeight(800)).isEqualTo(24);
        assertThat(PageLayout.footerHeight(100)).isEqualTo(24);
        assertThat(PageLayout.footerHeight(1500)).as("37.5 rounds up").isEqualTo(38);
        assertThat(PageLayout.of(100, 100, FooterSettings.DEFAULT).content()).isEqualTo(new Rectangle(0, 0, 100, 76));
        assertThatThrownBy(() -> PageLayout.of(0, 10, FooterSettings.DEFAULT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cornersParseFromTheirIds() {
        assertThat(Corner.parse("bottom-right")).isEqualTo(Corner.BOTTOM_RIGHT);
        assertThat(Corner.parse("top-left")).isEqualTo(Corner.TOP_LEFT);
        assertThat(Corner.parse("middle")).isNull();
        assertThat(Corner.parse(null)).isNull();
        assertThat(Corner.TOP_RIGHT.top()).isTrue();
        assertThat(Corner.TOP_RIGHT.right()).isTrue();
        assertThat(Corner.BOTTOM_LEFT.id()).isEqualTo("bottom-left");
    }
}
