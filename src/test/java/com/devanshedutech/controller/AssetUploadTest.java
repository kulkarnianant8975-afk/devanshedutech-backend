package com.devanshedutech.controller;

import com.devanshedutech.model.Asset;
import com.devanshedutech.repository.AssetRepository;
import com.devanshedutech.repository.BrochureChunkRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Boundary checks without allocating a 500 MB array or filling the disk. */
class AssetUploadTest {
    private static final long MB = 1024L * 1024;
    @TempDir Path media;
    private AssetRepository assets;
    private AssetController controller;

    @BeforeEach
    void setUp() {
        assets = mock(AssetRepository.class);
        when(assets.save(any(Asset.class))).thenAnswer(call -> call.getArgument(0));
        controller = new AssetController(assets, mock(BrochureChunkRepository.class));
        ReflectionTestUtils.setField(controller, "mediaDir", media.toString());
    }

    private MultipartFile file(long size, String type, byte[] header) throws Exception {
        MultipartFile file = mock(MultipartFile.class);
        when(file.getSize()).thenReturn(size);
        when(file.getContentType()).thenReturn(type);
        when(file.getInputStream()).thenAnswer(call -> new ByteArrayInputStream(header));
        doAnswer(call -> {
            Files.write(call.getArgument(0, Path.class), header);
            return null;
        }).when(file).transferTo(any(Path.class));
        return file;
    }

    @Test
    void acceptsExactly500MbVideoAndStreamsToDisk() throws Exception {
        MultipartFile file = file(500 * MB, "video/mp4", new byte[]{0,0,0,24,'f','t','y','p','i','s','o','m'});
        Asset result = controller.upload(file, "Large seminar", "VIDEO", null);
        assertEquals(500 * MB, result.getSizeBytes());
        assertEquals("video/mp4", result.getContentType());
        assertEquals("VIDEO", result.getType());
        assertTrue(Files.isRegularFile(media.resolve(result.getId() + ".mp4")));
        verify(file).transferTo(any(Path.class));
        verify(file, never()).getBytes();
        verify(assets).save(result);
    }

    @Test
    void acceptsExactly500MbPhotoAndPreservesActualMime() throws Exception {
        MultipartFile file = file(500 * MB, "image/png", new byte[]{(byte)137,80,78,71,13,10,26,10});
        Asset result = controller.upload(file, "Batch photograph", "IMAGE", null);
        assertEquals(500 * MB, result.getSizeBytes());
        assertEquals("image/png", result.getContentType());
        when(assets.findById(result.getId())).thenReturn(java.util.Optional.of(result));
        assertEquals("image/png", controller.download(result.getId()).getHeaders().getContentType().toString());
    }

    @Test
    void refusesOneByteOver500MbBeforeReadingOrWriting() throws Exception {
        for (String type : new String[]{"VIDEO", "IMAGE"}) {
            MultipartFile file = file(500 * MB + 1, "VIDEO".equals(type) ? "video/mp4" : "image/png", new byte[0]);
            ResponseStatusException error = assertThrows(ResponseStatusException.class,
                    () -> controller.upload(file, "Oversized", type, null));
            assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
            assertTrue(error.getReason().contains("500.0 MB"));
            verify(file, never()).getInputStream();
            verify(file, never()).transferTo(any(Path.class));
        }
        verify(assets, never()).save(any());
    }

    @Test
    void rejectsHtmlDisguisedAsPhotoAndSpoofedMimeSuffix() throws Exception {
        MultipartFile spoofed = file(50, "image/jpeg", "<html>malicious".getBytes());
        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, assertThrows(ResponseStatusException.class,
                () -> controller.upload(spoofed, "Fake", "IMAGE", null)).getStatusCode());
        MultipartFile suffix = file(50, "image/jpeg-evil", new byte[]{(byte)255,(byte)216,(byte)255});
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> controller.upload(suffix, "Fake", "IMAGE", null)).getStatusCode());
        verify(assets, never()).save(any());
    }
}
