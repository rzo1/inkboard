package dev.inkboard.core.target;

import dev.inkboard.spi.target.TargetDirectory;
import dev.inkboard.spi.target.TargetInfo;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** The core's implementation of the module SPI {@link TargetDirectory}: a read-only view of the stored targets. */
@ApplicationScoped
@Transactional
public class TargetDirectoryService implements TargetDirectory {

    @Inject
    private TargetService targets;

    @Override
    public List<TargetInfo> targets() {
        return targets.targets().stream().map(TargetDirectoryService::info).toList();
    }

    @Override
    public Optional<TargetInfo> target(String id) {
        return targets.findTarget(id).map(TargetDirectoryService::info);
    }

    static TargetInfo info(TargetEntity entity) {
        TargetData data = TargetData.of(entity);
        Locale locale = TargetData.parseLocale(data.locale());
        boolean located = data.latitude() != null && data.longitude() != null;
        return new TargetInfo(entity.getId(), data.name(), located ? data.latitude() : null,
                located ? data.longitude() : null, TargetData.zoneOrDefault(data.timezone()),
                locale == null ? Locale.GERMANY : locale);
    }
}
