package com.devanshedutech.controller;

import com.devanshedutech.service.VideoPosterService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.time.Duration;

/** Published reviews and cover images are viewable without a staff session. */
@RestController
@RequiredArgsConstructor
public class VideoPosterController {
    private final VideoPosterService posters;

    @GetMapping("/api/public/assets/{id}/poster")
    public ResponseEntity<Resource> poster(@PathVariable String id) {
        return posters.poster(id).map(path -> ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic())
                .body((Resource) new FileSystemResource(path)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
