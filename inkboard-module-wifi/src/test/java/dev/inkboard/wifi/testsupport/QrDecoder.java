package dev.inkboard.wifi.testsupport;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.NotFoundException;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.client.result.ParsedResult;
import com.google.zxing.client.result.ResultParser;
import com.google.zxing.client.result.WifiParsedResult;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.imageio.ImageIO;

/**
 * Reads the QR code in a rendered image with ZXing (test scope only), as a phone camera would: no character set
 * hint (ZXing guesses UTF-8 like the phones do), the whole image (with text and other widgets around the code).
 */
public final class QrDecoder {

    private QrDecoder() {
    }

    /** The decoded code. */
    public record Decoded(String text, String errorCorrection, WifiParsedResult wifi) {
    }

    public static BufferedImage image(byte[] png) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
            if (image == null) {
                throw new IllegalArgumentException("not an image");
            }
            return image;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Decoded decode(byte[] png) {
        return decode(image(png));
    }

    /** @throws AssertionError if there is no readable QR code */
    public static Decoded decode(BufferedImage image) {
        return tryDecode(image).orElseThrow(() -> new AssertionError("no QR code found"));
    }

    public static Optional<Decoded> tryDecode(BufferedImage image) {
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(image)));
        Map<DecodeHintType, Object> hints = Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE,
                DecodeHintType.POSSIBLE_FORMATS, List.of(BarcodeFormat.QR_CODE));
        Result result;
        try {
            result = new QRCodeReader().decode(bitmap, hints);
        } catch (NotFoundException e) {
            return Optional.empty();
        } catch (ReaderException e) {
            throw new AssertionError("QR code found but not readable: " + e, e);
        }
        Object level = result.getResultMetadata() == null ? null
                : result.getResultMetadata().get(ResultMetadataType.ERROR_CORRECTION_LEVEL);
        ParsedResult parsed = ResultParser.parseResult(result);
        return Optional.of(new Decoded(result.getText(), level == null ? null : level.toString(),
                parsed instanceof WifiParsedResult wifi ? wifi : null));
    }
}
