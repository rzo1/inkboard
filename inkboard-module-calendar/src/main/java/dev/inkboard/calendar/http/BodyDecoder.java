package dev.inkboard.calendar.http;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Turns response bytes into text: charset from {@code Content-Type}, default UTF-8, BOM removed.
 *
 * <p>iCalendar bodies are unfolded on the byte level before decoding: RFC 5545 folds at 75
 * <em>octets</em>, and simple generators split multi-byte UTF-8 characters across the fold
 * ("GrÃ" CRLF SPACE "¶Ã\u009fe"). Unfolding after decoding would turn those into
 * replacement characters.
 */
final class BodyDecoder {

    private static final byte[] VCALENDAR = "BEGIN:VCALENDAR".getBytes(StandardCharsets.US_ASCII);

    private BodyDecoder() {
    }

    static String decode(byte[] bytes, String contentType) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        Charset charset = charsetOf(contentType);
        int offset = 0;
        if (charset.equals(StandardCharsets.UTF_8) && bytes.length >= 3
                && (bytes[0] & 0xff) == 0xef && (bytes[1] & 0xff) == 0xbb && (bytes[2] & 0xff) == 0xbf) {
            offset = 3;
        }
        byte[] content = bytes;
        int length = bytes.length - offset;
        if (startsWithVCalendar(bytes, offset)) {
            content = unfold(bytes, offset);
            offset = 0;
            length = content.length;
        }
        String text = declaresCharset(contentType)
                ? new String(content, offset, length, charset)
                : utf8OrWindows1252(content, offset, length);
        if (!text.isEmpty() && text.charAt(0) == '﻿') {
            text = text.substring(1);
        }
        return text;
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

    /** Removes CRLF/LF followed by one space or tab (RFC 5545 section 3.1). */
    static byte[] unfold(byte[] bytes, int offset) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(bytes.length);
        int i = offset;
        while (i < bytes.length) {
            byte b = bytes[i];
            if (b == '\r' && i + 2 < bytes.length && bytes[i + 1] == '\n' && isFoldSpace(bytes[i + 2])) {
                i += 3;
                continue;
            }
            if (b == '\n' && i + 1 < bytes.length && isFoldSpace(bytes[i + 1])) {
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

    /**
     * Without a declared charset: UTF-8 if the bytes are <em>mostly</em> valid UTF-8, otherwise
     * windows-1252 (a superset of ISO-8859-1 that old exporters use), so "Grüße" in Latin-1 does not
     * become U+FFFD. "Mostly" means: at least one trustworthy valid multi-byte sequence (see
     * {@link #accidental}) and no more invalid sequences than trustworthy ones, or no invalid and no
     * suspicious sequence at all (plain ASCII). Then only the invalid
     * sequences become U+FFFD; one cut-off character must not turn every umlaut of a UTF-8 feed
     * into mojibake. Latin-1 text with umlauts has invalid sequences and (practically) no valid
     * multi-byte ones.
     */
    static String utf8OrWindows1252(byte[] bytes, int offset, int length) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer in = ByteBuffer.wrap(bytes, offset, length);
        CharBuffer out = CharBuffer.allocate(length + 1); // UTF-8 never yields more chars than bytes
        int invalid = 0;
        while (true) {
            CoderResult result = decoder.decode(in, out, true);
            if (result.isError()) {
                invalid++;
                in.position(in.position() + result.length());
            } else {
                decoder.flush(out);
                break;
            }
        }
        int trustworthy = 0;
        int suspicious = 0;
        for (int i = 0; i < out.position(); i++) {
            char c = out.get(i);
            if (c >= 0x80 && !Character.isLowSurrogate(c)) {
                if (accidental(c)) {
                    suspicious++;
                } else {
                    trustworthy++;
                }
            }
        }
        if (invalid == 0 && (trustworthy > 0 || suspicious == 0)) {
            return out.flip().toString();
        }
        if (trustworthy > 0 && invalid <= trustworthy) {
            return new String(bytes, offset, length, StandardCharsets.UTF_8); // bad sequences -> U+FFFD
        }
        return new String(bytes, offset, length, Charset.forName("windows-1252"));
    }

    /**
     * A character that a valid UTF-8 sequence decodes to, but that windows-1252 text produces by
     * accident: a Western-European letter directly followed by a windows-1252 quote, dash,
     * ellipsis or degree sign (0x80..0xBF). Â/Ã + x give C1 controls, Æ..Í give U+0180..U+036F
     * (Latin Extended-B, IPA, combining marks), Ö gives U+0580..U+05BF, Ü U+0700..U+073F and ß
     * U+07C0..U+07FF ("ß“" is U+07D3). Such characters are no evidence for UTF-8; Hebrew and Arabic
     * letters (U+05D0.., U+0620..) and everything from three-byte sequences on still are.
     */
    private static boolean accidental(char c) {
        return c <= 0x9F || (c >= 0x180 && c < 0x370) || (c >= 0x580 && c < 0x5C0) || (c >= 0x700 && c < 0x740)
                || (c >= 0x7C0 && c < 0x800) || c == '�';
    }

    private static boolean declaresCharset(String contentType) {
        if (contentType == null) {
            return false;
        }
        for (String part : contentType.split(";")) {
            String p = part.trim().toLowerCase(Locale.ROOT);
            if (p.startsWith("charset=")) {
                try {
                    Charset.forName(p.substring("charset=".length()).trim().replace("\"", ""));
                    return true;
                } catch (IllegalArgumentException e) {
                    return false;
                }
            }
        }
        return false;
    }

    static Charset charsetOf(String contentType) {
        if (contentType != null) {
            for (String part : contentType.split(";")) {
                String p = part.trim();
                if (p.toLowerCase(Locale.ROOT).startsWith("charset=")) {
                    String name = p.substring("charset=".length()).trim().replace("\"", "");
                    try {
                        return Charset.forName(name);
                    } catch (IllegalArgumentException e) {
                        return StandardCharsets.UTF_8;
                    }
                }
            }
        }
        return StandardCharsets.UTF_8;
    }
}
