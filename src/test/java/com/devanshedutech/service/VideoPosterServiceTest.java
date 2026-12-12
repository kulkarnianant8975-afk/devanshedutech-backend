package com.devanshedutech.service;

import com.devanshedutech.model.Asset;
import com.devanshedutech.repository.AssetRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.*;
import java.util.Optional;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VideoPosterServiceTest {
    private static final String ID = "99cbdcc8-0822-4f89-84dd-696924569acc";
    @TempDir Path media;
    private AssetRepository assets;
    private VideoPosterService.PosterExtractor extractor;
    private VideoPosterService posters;
    @BeforeEach void setUp() {
        assets = mock(AssetRepository.class);
        extractor = mock(VideoPosterService.PosterExtractor.class);
        posters = new VideoPosterService(assets, media, extractor);
    }
    private Asset uploaded() throws Exception {
        Asset asset = Asset.builder().id(ID).name("Student").type("VIDEO").active(true)
                .url("/api/assets/" + ID + "/download").build();
        when(assets.findById(ID)).thenReturn(Optional.of(asset));
        Files.write(media.resolve(ID + ".mp4"), new byte[]{1});
        return asset;
    }
    @Test void generatesOnceThenReturnsCachedJpegWithoutReopeningVideo() throws Exception {
        uploaded();
        when(extractor.extract(any(), any())).thenAnswer(call -> {
            Files.write(call.getArgument(1, Path.class), new byte[]{(byte)255,(byte)216,(byte)255});
            return true;
        });
        Path path = posters.poster(ID).orElseThrow();
        assertEquals(media.resolve("posters").resolve(ID + ".jpg"), path);
        assertEquals(path, posters.poster(ID).orElseThrow());
        assertEquals(3, Files.size(path));
        verify(extractor).extract(eq(media.resolve(ID + ".mp4")), any());
        try (var files = Files.list(media.resolve("posters"))) {
            assertEquals(1, files.count(), "Temporary files must be removed after atomic publication.");
        }
    }
    @Test void inactiveAssetCannotBypassCheckWithExistingCachedPoster() throws Exception {
        Asset asset = uploaded(); asset.setActive(false);
        Files.createDirectories(media.resolve("posters"));
        Files.write(media.resolve("posters").resolve(ID + ".jpg"), new byte[]{1});
        assertTrue(posters.poster(ID).isEmpty());
        verifyNoInteractions(extractor);
    }
    @Test void externalDriveAndPrivateNetworkUrlsNeverReachExtractorEvenWithLocalFile() throws Exception {
        Asset asset = uploaded();
        for (String url : new String[]{"https://drive.google.com/file/d/test/view", "http://169.254.169.254/latest/meta-data/",
                "file:///etc/passwd", "http://localhost:8080/api/assets/" + ID + "/download"}) {
            asset.setUrl(url);
            assertTrue(posters.poster(ID).isEmpty());
        }
        verifyNoInteractions(extractor);
    }
    @Test void invalidIdMissingAssetOrMissingFileCannotStartAProcess() throws Exception {
        assertTrue(posters.poster("../../etc/passwd").isEmpty());
        verifyNoInteractions(assets);
        assertTrue(posters.poster(ID).isEmpty());
        uploaded(); Files.delete(media.resolve(ID + ".mp4"));
        assertTrue(posters.poster(ID).isEmpty());
        verifyNoInteractions(extractor);
    }
    @Test void failedExtractionLeavesNoEmptyCachedFile() throws Exception {
        uploaded();
        when(extractor.extract(any(), any())).thenReturn(false);
        assertTrue(posters.poster(ID).isEmpty());
        assertFalse(Files.exists(media.resolve("posters").resolve(ID + ".jpg")));
        try (var files = Files.list(media.resolve("posters"))) { assertEquals(0, files.count()); }
    }
    @Test void atMostTwoConcurrentExtractionsRunAndExcessRequestsAreBounded() throws Exception {
        uploaded();
        CountDownLatch started = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        when(extractor.extract(any(), any())).thenAnswer(call -> {
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test extraction timed out");
            return false;
        });
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = executor.submit(() -> posters.poster(ID));
            Future<?> second = executor.submit(() -> posters.poster(ID));
            assertTrue(started.await(3, TimeUnit.SECONDS));
            ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> posters.poster(ID));
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
            verify(extractor, times(2)).extract(any(), any());
            release.countDown(); first.get(3, TimeUnit.SECONDS); second.get(3, TimeUnit.SECONDS);
        } finally {
            release.countDown(); executor.shutdownNow();
        }
    }
    @Test void actualFfmpegExtractsARealJpegWhenInstalled() throws Exception {
        Process version;
        try {
            version = new ProcessBuilder("ffmpeg", "-version").redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (java.io.IOException e) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "ffmpeg is optional on the host; installed in the runtime image.");
            return;
        }
        try {
            org.junit.jupiter.api.Assumptions.assumeTrue(version.waitFor(2, TimeUnit.SECONDS) && version.exitValue() == 0);
        } finally { if (version.isAlive()) version.destroyForcibly(); }
        uploaded();
        Process fixture = new ProcessBuilder("ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-f", "lavfi",
                "-i", "color=c=orange:s=320x180:d=1", "-c:v", "mpeg4", "-threads", "1", "-y", media.resolve(ID + ".mp4").toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            assertTrue(fixture.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, fixture.exitValue());
        } finally { if (fixture.isAlive()) fixture.destroyForcibly(); }
        VideoPosterService realPosters = new VideoPosterService(assets, media.toString());
        Path jpeg = realPosters.poster(ID).orElseThrow();
        var image = javax.imageio.ImageIO.read(jpeg.toFile());
        assertNotNull(image, "Generated file must be an actual decodable JPEG, not just a filename.");
        assertEquals(320, image.getWidth());
        assertEquals(180, image.getHeight());
    }

}
