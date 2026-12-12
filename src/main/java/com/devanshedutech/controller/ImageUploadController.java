package com.devanshedutech.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.core.io.Resource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;

/** Website photographs share durable local storage with the media library. */
@RestController
public class ImageUploadController {
    @Value("${app.crm.media-dir:/var/lib/devansh/media}")
    private String mediaDir;
    private static final Map<String, String> EXTENSIONS = Map.of(
            "image/jpeg", ".jpg", "image/png", ".png", "image/webp", ".webp");

    @PostMapping("/api/upload/image")
    @PreAuthorize("hasAuthority('PERM_CONTENT_MANAGE')")
    public Map<String, String> uploadImage(@RequestParam("file") MultipartFile file,
            @RequestParam(value = "folder", defaultValue = "general") String folder) throws IOException {
        String type = file.getContentType();
        if (file.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a photo first.");
        if (file.getSize() > 500L * 1024 * 1024)
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Photos can be up to 500 MB.");
        if (type == null || !EXTENSIONS.containsKey(type))
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Choose a JPG, PNG or WebP photo.");
        MediaFileValidation.validate(file, type);
        Path dir = Paths.get(mediaDir, "images").toAbsolutePath();
        Files.createDirectories(dir);
        String name = UUID.randomUUID() + EXTENSIONS.get(type);
        file.transferTo(dir.resolve(name));
        return Map.of("url", "/api/public/images/" + name);
    }

    @GetMapping("/api/public/images/{name}")
    public ResponseEntity<Resource> image(@PathVariable String name) {
        if (!name.matches("[a-f0-9-]{36}\\.(jpg|png|webp)")) return ResponseEntity.notFound().build();
        Path path = Paths.get(mediaDir, "images", name);
        if (!Files.isRegularFile(path)) return ResponseEntity.notFound().build();
        String type = name.endsWith(".png") ? "image/png" : name.endsWith(".webp") ? "image/webp" : "image/jpeg";
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type))
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.maxAge(java.time.Duration.ofDays(30)).cachePublic())
                .body(new FileSystemResource(path));
    }
}
