package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.Playlist.Action;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlaylistTest {

    private static final List<String> PAGES = List.of("a", "b", "c");

    @Test
    void rotatesForwardAndWrapsAround() {
        assertThat(Playlist.advance(PAGES, null, -1, Action.ROTATE)).isZero();
        assertThat(Playlist.advance(PAGES, "a", 0, Action.ROTATE)).isEqualTo(1);
        assertThat(Playlist.advance(PAGES, "c", 2, Action.NEXT)).isZero();
    }

    @Test
    void previousGoesBackAndWraps() {
        assertThat(Playlist.advance(PAGES, null, -1, Action.PREVIOUS)).isEqualTo(2);
        assertThat(Playlist.advance(PAGES, "a", 0, Action.PREVIOUS)).isEqualTo(2);
        assertThat(Playlist.advance(PAGES, "b", 1, Action.PREVIOUS)).isZero();
    }

    @Test
    void aRemovedPageIsReplacedByItsSuccessor() {
        List<String> withoutB = List.of("a", "c");
        assertThat(Playlist.advance(withoutB, "b", 1, Action.ROTATE)).isEqualTo(1);
        assertThat(Playlist.advance(withoutB, "b", 1, Action.PREVIOUS)).isZero();
        assertThat(Playlist.advance(List.of("a"), "z", 5, Action.ROTATE)).isZero();
        assertThat(Playlist.advance(List.of(), "a", 0, Action.ROTATE)).isEqualTo(-1);
    }

    @Test
    void actionsNeverFailToParse() {
        assertThat(Action.parse("next")).isEqualTo(Action.NEXT);
        assertThat(Action.parse(" PREV ")).isEqualTo(Action.PREVIOUS);
        assertThat(Action.parse("previous")).isEqualTo(Action.PREVIOUS);
        assertThat(Action.parse("sideways")).isEqualTo(Action.ROTATE);
        assertThat(Action.parse("")).isEqualTo(Action.ROTATE);
        assertThat(Action.parse(null)).isEqualTo(Action.ROTATE);
    }
}
