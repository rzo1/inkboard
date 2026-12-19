package dev.inkboard.core.about;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Version and license texts of the "Über" page, as the build packs them into the core. */
class AboutInfoTest {

    @Test
    void theVersionComesFromTheFilteredBuildProperties() {
        assertThat(AboutInfo.version()).isNotBlank().isNotEqualTo(AboutInfo.UNKNOWN).doesNotContain("${");
    }

    @Test
    void theLicenseTextsOfTheRepositoryAreBundled() {
        assertThat(AboutInfo.document("third-party")).hasValueSatisfying(text -> assertThat(text)
                .contains("TwelveMonkeys").contains("Bootstrap"));
        assertThat(AboutInfo.document("license")).hasValueSatisfying(text -> assertThat(text).contains("License"));
        assertThat(AboutInfo.document("notice")).isPresent();
    }

    @Test
    void unknownDocumentsAreEmpty() {
        assertThat(AboutInfo.document("../pom.xml")).isEmpty();
        assertThat(AboutInfo.document("THIRD_PARTY.md")).isEmpty();
        assertThat(AboutInfo.document(null)).isEmpty();
    }
}
