package com.devanshedutech.service;

import com.devanshedutech.model.Asset;
import com.devanshedutech.repository.AssetRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.*;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Cached frames from local uploaded videos. External URLs never reach ffmpeg. */
@Service
public class VideoPosterService {
    @FunctionalInterface
    interface PosterExtractor { boolean extract(Path video, Path jpeg) throws IOException, InterruptedException; }
    private final AssetRepository assets;
    private final Path mediaDir;
    private final PosterExtractor extractor;
    private final Semaphore slots = new Semaphore(2, true);

    @Autowired
    public VideoPosterService(AssetRepository assets,
            @Value("${app.crm.media-dir:/var/lib/devansh/media}") String mediaDir) {
        this(assets, Paths.get(mediaDir), VideoPosterService::extractFrame);
    }

    VideoPosterService(AssetRepository assets, Path mediaDir, PosterExtractor extractor) {
        this.assets = assets;
        this.mediaDir = mediaDir.toAbsolutePath();
        this.extractor = extractor;
    }

    public static boolean isUploadedVideo(Asset asset) {
        return "VIDEO".equals(asset.getType())
                && ("/api/assets/" + asset.getId() + "/download").equals(asset.getUrl());
    }

    public static String posterUrl(String id) { return "/api/public/assets/" + id + "/poster"; }

    public Optional<Path> poster(String id) {
        try {
            if (!UUID.fromString(id).toString().equalsIgnoreCase(id)) return Optional.empty();
        } catch (IllegalArgumentException e) { return Optional.empty(); }
        Asset asset = assets.findById(id).orElse(null);
        if (asset == null || !asset.isActive() || !isUploadedVideo(asset)) return Optional.empty();
        Path source = mediaDir.resolve(id + ".mp4");
        Path cached = mediaDir.resolve("posters").resolve(id + ".jpg");
        if (!Files.isRegularFile(source)) return Optional.empty();
        try {
            if (Files.isRegularFile(cached) && Files.size(cached) > 0) return Optional.of(cached);
            if (!slots.tryAcquire(1, TimeUnit.SECONDS)) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Video preview is being prepared. Try again shortly.");
            }
            Path temporary = null;
            try {
                // Another request may have finished this same poster while this one waited.
                if (Files.isRegularFile(cached) && Files.size(cached) > 0) return Optional.of(cached);
                Files.createDirectories(cached.getParent());
                temporary = Files.createTempFile(cached.getParent(), id + ".", ".jpg");
                if (!extractor.extract(source, temporary) || Files.size(temporary) == 0) return Optional.empty();
                try {
                    Files.move(temporary, cached, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temporary, cached, StandardCopyOption.REPLACE_EXISTING);
                }
                return Optional.of(cached);
            } finally {
                try {
                    if (temporary != null) Files.deleteIfExists(temporary);
                } finally {
                    slots.release();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static boolean extractFrame(Path video, Path jpeg) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error",
                "-protocol_whitelist", "file,pipe", "-max_alloc", "67108864", "-threads", "1", "-ss", "0.5", "-f", "mov", "-i", video.toString(),
                "-frames:v", "1", "-vf", "scale=w='min(600,iw)':h=-2", "-q:v", "3",
                "-y", jpeg.toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            return process.waitFor(8, TimeUnit.SECONDS) && process.exitValue() == 0;
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
