package dev.inkboard.transit.provider;

import dev.inkboard.transit.model.Attribution;

import java.net.URI;
import java.util.Locale;

/**
 * Attribution texts per provider. Sources checked on 2026-12-06.
 */
public final class Attributions {

    /**
     * EFA-BW / MobiData BW. The MobiData BW dataset "Gebündelte Echtzeit-Fahrplandaten ÖPNV Baden-Württemberg"
     * (TRIAS-API and EFA-JSON-API) is published under "Datenlizenz Deutschland – Namensnennung – Version 2.0"
     * (dl-de/by-2-0), which requires naming the data provider (NVBW) and the license with a link.
     */
    public static final Attribution EFA_BW = new Attribution(
            "NVBW / EFA-BW, dl-de/by-2-0",
            "Fahrplan- und Echtzeitdaten: NVBW – Nahverkehrsgesellschaft Baden-Württemberg mbH (EFA-BW, MobiData BW), "
                    + "Datenlizenz Deutschland – Namensnennung – Version 2.0 (www.govdata.de/dl-de/by-2-0)",
            "Datenlizenz Deutschland – Namensnennung – Version 2.0",
            URI.create("https://www.govdata.de/dl-de/by-2-0"));

    /**
     * VVS EFA instance ({@code www3.vvs.de/mngvvs}). No license for automated use of this endpoint was found;
     * the data is the same EFA-BW data pool, so NVBW is named as well.
     */
    public static final Attribution VVS = new Attribution(
            "VVS / NVBW (EFA)",
            "Fahrplan- und Echtzeitdaten: Verkehrs- und Tarifverbund Stuttgart GmbH (VVS) und NVBW – "
                    + "Nahverkehrsgesellschaft Baden-Württemberg mbH (EFA)",
            "Nutzungsbedingungen des Anbieters",
            null);

    /**
     * DB OpenBoards. The DB API Marketplace lists as license of OpenBoards (version 1.0.213, checked 2026-12-06)
     * the "Nutzungsbedingungen Web-Bahnhofstafel" of DB InfraGO AG, not CC BY 4.0. Naming DB InfraGO AG as
     * source is what both variants require. The terms prescribe no wording (checked 2026-12-06), so the image
     * prefix is localized like the others ("Data: DB InfraGO AG" in English).
     */
    public static final Attribution DB_OPENBOARDS = new Attribution(
            "DB InfraGO AG",
            "Abfahrtsdaten: DB InfraGO AG (OpenBoards, DB API Marketplace), Nutzungsbedingungen Web-Bahnhofstafel",
            "Nutzungsbedingungen Web-Bahnhofstafel (DB InfraGO AG)",
            URI.create("https://db.info/nutzungsbedingungen-web-bahnhofstafel"));

    private Attributions() {
    }

    /** Attribution for an EFA instance, chosen by host name; unknown hosts get a generic text naming the host. */
    public static Attribution forEfaHost(String host) {
        String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
        if (h.equals("efa-bw.de") || h.endsWith(".efa-bw.de") || h.endsWith("mobidata-bw.de")) {
            return EFA_BW;
        }
        if (h.equals("vvs.de") || h.endsWith(".vvs.de")) {
            return VVS;
        }
        return new Attribution(h, "Fahrplandaten: EFA-Instanz " + h, "Nutzungsbedingungen des Anbieters",
                null);
    }
}
