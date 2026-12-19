package dev.inkboard.waste.ical;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Locale;

/**
 * Turns the bytes of an ICS answer into text: charset from {@code Content-Type} (default UTF-8, with a fallback to
 * windows-1252 when no charset is declared and the bytes are no valid UTF-8, as some municipal exports are), BOM
 * removed, folded lines joined on the byte level (RFC 5545 folds at 75 <em>octets</em>; simple generators split a
 * multi-byte character across the fold, which would become replacement characters if unfolded after decoding).
 */
public final class IcsText {

    private static final byte[] VCALENDAR = "BEGIN:VCALENDAR".getBytes(StandardCharsets.US_ASCII);

    private IcsText() {
    }

    /** True if the text contains a {@code BEGIN:VCALENDAR} line (anything else is an HTML login page, JSON, ...). */
    public static boolean looksLikeICalendar(String text) {
        if (text == null) {
            return false;
        }
        String needle = "BEGIN:VCALENDAR";
        for (int i = 0; i + needle.length() <= text.length(); i++) {
            if (text.regionMatches(true, i, needle, 0, needle.length())) {
                return true;
            }
        }
        return false;
    }

    public static String decode(byte[] bytes, String contentType) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        Charset declared = declaredCharset(contentType);
        int offset = bytes.length >= 3 && (bytes[0] & 0xff) == 0xef && (bytes[1] & 0xff) == 0xbb
                && (bytes[2] & 0xff) == 0xbf ? 3 : 0;
        byte[] content = startsWithVCalendar(bytes, offset) ? unfold(bytes, offset) : slice(bytes, offset);
        String text;
        if (declared != null) {
            text = new String(content, declared);
        } else {
            try {
                text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(content)).toString();
            } catch (CharacterCodingException e) {
                text = new String(content, Charset.forName("windows-1252"));
            }
        }
        return !text.isEmpty() && text.charAt(0) == '\uFEFF' ? text.substring(1) : text;
    }

    private static byte[] slice(byte[] bytes, int offset) {
        byte[] out = new byte[bytes.length - offset];
        System.arraycopy(bytes, offset, out, 0, out.length);
        return out;
    }

    static Charset declaredCharset(String contentType) {
        if (contentType == null) {
            return null;
        }
        for (String part : contentType.split(";")) {
            String trimmed = part.strip();
            if (trimmed.toLowerCase(Locale.ROOT).startsWith("charset=")) {
                String name = trimmed.substring(8).strip().replace("\"", "");
                try {
                    return Charset.forName(name);
                } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
                    return null;
                }
            }
        }
        return null;
    }

    static boolean startsWithVCalendar(byte[] bytes, int offset) {
        int i = offset;
        while (i < bytes.length && (bytes[i] == ' ' || bytes[i] == '\t' || bytes[i] == '\r' || bytes[i] == '\n')) {
            i++;
        }
        if (bytes.length - i < VCALENDAR.length) {
            return false;
        }
        for (int k = 0; k < VCALENDAR.length; k++) {
            if (Character.toUpperCase(bytes[i + k]) != VCALENDAR[k]) {
                return false;
            }
        }
        return true;
    }

    /** Removes CRLF/LF/CR followed by one space or tab (RFC 5545 section 3.1). */
    static byte[] unfold(byte[] bytes, int offset) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(bytes.length);
        int i = offset;
        while (i < bytes.length) {
            byte b = bytes[i];
            if (b == '\r' && i + 2 < bytes.length && bytes[i + 1] == '\n' && isFoldSpace(bytes[i + 2])) {
                i += 3;
                continue;
            }
            if ((b == '\n' || b == '\r') && i + 1 < bytes.length && isFoldSpace(bytes[i + 1])) {
                i += 2;
                continue;
            }
            out.write(b);
            i++;
        }
        return out.toByteArray();
    }

    private static boolean isFoldSpace(byte b) {
        return b == ' ' || b == '\t';
    }
}
