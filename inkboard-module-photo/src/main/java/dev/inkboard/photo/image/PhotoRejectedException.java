package dev.inkboard.photo.image;

import java.util.Objects;

/**
 * An upload that cannot become a photo. The web layer turns the {@link Reason} into the API error (status and
 * code); the message is English and safe to show (it never contains the uploaded bytes).
 */
public final class PhotoRejectedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why an upload was refused, with the HTTP status and the API error code it maps to. */
    public enum Reason {
        /** No bytes at all. */
        EMPTY(400, "empty_upload"),
        /** More bytes than the configured upload limit. */
        TOO_LARGE(413, "too_large"),
        /** Not a JPEG (sniffed from the content, never from the name or Content-Type): PNG, WebP, GIF, ... */
        UNSUPPORTED_FORMAT(415, "unsupported_format"),
        /** HEIC/HEIF (iPhone camera format): not decodable here; the message tells how to get a JPEG. */
        HEIC(415, "heic_unsupported"),
        /** The frame header announces more pixels than allowed (decompression bomb guard), checked before decoding. */
        TOO_MANY_PIXELS(400, "too_many_pixels"),
        /** More scans than any real JPEG has: decode time grows with pixels x scans, refused before decoding. */
        TOO_MANY_SCANS(400, "too_many_scans"),
        /** No usable frame header, cut off, or the data cannot be decoded. */
        CORRUPT(400, "corrupt_image");

        private final int status;
        private final String code;

        Reason(int status, String code) {
            this.status = status;
            this.code = code;
        }

        public int status() {
            return status;
        }

        public String code() {
            return code;
        }
    }

    private final Reason reason;

    public PhotoRejectedException(Reason reason, String message) {
        super(message);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public PhotoRejectedException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public Reason reason() {
        return reason;
    }
}
