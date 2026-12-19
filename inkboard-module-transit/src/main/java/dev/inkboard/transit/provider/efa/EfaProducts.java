package dev.inkboard.transit.provider.efa;

import dev.inkboard.transit.model.ProductClass;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Maps EFA product classes ({@code transportation.product.class}, {@code productClasses}) to
 * {@link ProductClass}. EFA (Mentz) classes: 0 train (generic), 1 S-Bahn, 2 U-Bahn, 3 Stadtbahn, 4 tram,
 * 5 city bus, 6 regional bus, 7 express bus, 8 cable car / rack railway, 9 ship, 10 on-demand (AST),
 * 11 other, 13 regional train, 14 national train, 15 international train, 16 high-speed train,
 * 17 rail replacement bus, 18 rail shuttle, 19 citizen bus, 99/100 footpath.
 * Observed on 2026-12-06: EFA-BW sends class 13 for MEX12/MEX18 ("R-Bahn") and 5 for bus 664,
 * VVS sends class 0 for the same trains.
 */
public final class EfaProducts {

    private static final Pattern LONG_DISTANCE = Pattern.compile("^(ICE|IC|EC|ECE|EN|NJ|RJ|RJX|TGV|FLX|D)\\s*\\d*$");
    private static final Pattern S_BAHN = Pattern.compile("^S\\s*\\d+[A-Z]?$");

    private EfaProducts() {
    }

    /**
     * @param productClass EFA class, may be {@code null}
     * @param productName  {@code transportation.product.name}, may be {@code null}
     * @param lineNumber   {@code transportation.number}, may be {@code null}; refines the generic class 0
     */
    public static ProductClass map(Integer productClass, String productName, String lineNumber) {
        if (productClass == null) {
            return fromName(productName, lineNumber);
        }
        return switch (productClass) {
            case 0 -> refineTrain(productName, lineNumber);
            case 1 -> ProductClass.S_BAHN;
            case 2 -> ProductClass.U_BAHN;
            case 3, 4 -> ProductClass.TRAM;
            case 5, 6, 7, 10, 17, 19 -> ProductClass.BUS;
            case 9 -> ProductClass.FERRY;
            case 13, 18 -> ProductClass.REGIONAL_TRAIN;
            case 14, 15, 16 -> ProductClass.LONG_DISTANCE_TRAIN;
            default -> ProductClass.OTHER;
        };
    }

    /** Class only (stop finder {@code productClasses}); footpaths and unknown classes give {@code null}. */
    public static ProductClass mapClass(int productClass) {
        ProductClass p = map(productClass, null, null);
        return p == ProductClass.OTHER ? null : p;
    }

    private static ProductClass refineTrain(String productName, String lineNumber) {
        String number = lineNumber == null ? "" : lineNumber.strip().toUpperCase(Locale.ROOT);
        String name = productName == null ? "" : productName.toUpperCase(Locale.ROOT);
        if (LONG_DISTANCE.matcher(number).matches() || name.contains("ICE") || name.contains("INTERCITY")
                || name.equals("IC") || name.equals("EC")) {
            return ProductClass.LONG_DISTANCE_TRAIN;
        }
        if (S_BAHN.matcher(number).matches() || name.contains("S-BAHN")) {
            return ProductClass.S_BAHN;
        }
        return ProductClass.REGIONAL_TRAIN;
    }

    private static ProductClass fromName(String productName, String lineNumber) {
        String name = productName == null ? "" : productName.toLowerCase(Locale.ROOT);
        if (name.contains("bus")) {
            return ProductClass.BUS;
        }
        if (name.contains("s-bahn")) {
            return ProductClass.S_BAHN;
        }
        if (name.contains("u-bahn")) {
            return ProductClass.U_BAHN;
        }
        if (name.contains("tram") || name.contains("straßenbahn") || name.contains("stadtbahn")) {
            return ProductClass.TRAM;
        }
        if (name.contains("bahn") || name.contains("zug") || name.contains("train")) {
            return refineTrain(productName, lineNumber);
        }
        if (name.contains("schiff") || name.contains("fähre") || name.contains("ferry")) {
            return ProductClass.FERRY;
        }
        return ProductClass.OTHER;
    }
}
