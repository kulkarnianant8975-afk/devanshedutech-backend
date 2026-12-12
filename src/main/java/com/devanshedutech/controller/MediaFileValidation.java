package com.devanshedutech.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Inspect only the header, never load a 500 MB upload into the Java heap. */
final class MediaFileValidation {
    private MediaFileValidation() {}
    static void validate(MultipartFile file, String type) {
        try (var input = file.getInputStream()) {
            byte[] h = input.readNBytes(16);
            String ascii = new String(h, StandardCharsets.ISO_8859_1);
            boolean valid = switch (type) {
                case "image/jpeg" -> h.length >= 3 && (h[0] & 255) == 255 && (h[1] & 255) == 216 && (h[2] & 255) == 255;
                case "image/png" -> h.length >= 8 && java.util.Arrays.equals(java.util.Arrays.copyOf(h, 8), new byte[]{(byte)137,80,78,71,13,10,26,10});
                case "image/webp" -> ascii.startsWith("RIFF") && ascii.length() >= 12 && ascii.substring(8,12).equals("WEBP");
                case "application/pdf" -> ascii.startsWith("%PDF-");
                case "video/mp4", "video/3gpp" -> ascii.length() >= 8 && ascii.substring(4,8).equals("ftyp");
                default -> false;
            };
            if (!valid) throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "The file contents do not match its format. Export a valid photo, PDF or MP4 and try again.");
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The uploaded file could not be read.");
        }
    }
}
