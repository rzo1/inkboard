package dev.inkboard.wifi.qr;

import io.nayuki.qrcodegen.QrCode;
import io.nayuki.qrcodegen.QrSegment;
import java.util.BitSet;

/**
 * The module matrix of a Wi-Fi QR code: error correction level M (fixed, never boosted), the smallest version that
 * holds the payload, the mask chosen by the standard's penalty rules (deterministic). Text that is not purely
 * numeric or alphanumeric is encoded in byte mode as UTF-8 without an ECI header, as phones' own Wi-Fi sharing codes
 * do.
 *
 * <p>Encoded by {@code io.nayuki:qrcodegen} (MIT).
 */
public final class WifiQr {

    /** White modules around the code that every reader needs (ISO/IEC 18004: at least 4). */
    public static final int QUIET_ZONE = 4;

    private final int size;
    private final BitSet dark;

    private WifiQr(int size, BitSet dark) {
        this.size = size;
        this.dark = dark;
    }

    public static WifiQr encode(String text) {
        QrCode code = QrCode.encodeSegments(QrSegment.makeSegments(text), QrCode.Ecc.MEDIUM, QrCode.MIN_VERSION,
                QrCode.MAX_VERSION, -1, false);
        BitSet dark = new BitSet(code.size * code.size);
        for (int y = 0; y < code.size; y++) {
            for (int x = 0; x < code.size; x++) {
                if (code.getModule(x, y)) {
                    dark.set(y * code.size + x);
                }
            }
        }
        return new WifiQr(code.size, dark);
    }

    /** Modules per side, without the quiet zone (21 for version 1, 4 more per version). */
    public int size() {
        return size;
    }

    /** Modules per side including the quiet zone on both sides. */
    public int sizeWithQuietZone() {
        return size + 2 * QUIET_ZONE;
    }

    /** Whether the module at column {@code x}, row {@code y} (0-based, without quiet zone) is dark. */
    public boolean dark(int x, int y) {
        return x >= 0 && y >= 0 && x < size && y < size && dark.get(y * size + x);
    }
}
