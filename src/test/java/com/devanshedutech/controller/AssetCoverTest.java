package com.devanshedutech.controller;

import com.devanshedutech.model.Asset;
import com.devanshedutech.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AssetCoverTest {
    private AssetRepository assets;
    private AssetController controller;
    @BeforeEach void setUp() {
        assets = mock(AssetRepository.class);
        when(assets.save(any())).thenAnswer(call -> call.getArgument(0));
        controller = new AssetController(assets, mock(BrochureChunkRepository.class));
    }
    private AssetController.AssetRequest request(String cover) {
        var request = new AssetController.AssetRequest();
        request.setName("Student testimonial"); request.setType("VIDEO");
        request.setUrl("https://drive.google.com/file/d/test/view"); request.setCoverUrl(cover);
        return request;
    }
    @Test void createStoresTrimmedHttpOrUploadedCover() {
        assertEquals("https://example.com/photo.jpg", controller.create(request("  https://example.com/photo.jpg  ")).getCoverUrl());
        assertEquals("/api/public/images/photo.jpg", controller.create(request("/api/public/images/photo.jpg")).getCoverUrl());
    }
    @Test void patchCanReplaceOrClearCoverWithoutChangingVideo() {
        Asset asset = Asset.builder().id("video").type("VIDEO").url("https://drive.google.com/file/d/test/view").build();
        when(assets.findById("video")).thenReturn(Optional.of(asset));
        var request = new AssetController.AssetRequest(); request.setCoverUrl("/api/public/images/a.jpg");
        assertEquals("/api/public/images/a.jpg", controller.update("video", request).getCoverUrl());
        request.setCoverUrl("");
        assertNull(controller.update("video", request).getCoverUrl());
        assertEquals("https://drive.google.com/file/d/test/view", asset.getUrl());
    }
    @Test void rejectsExecutableProtocolRelativeCredentialedOrEscapingCovers() {
        for (String cover : new String[]{"javascript:alert(1)", "data:image/svg+xml,evil", "//evil.example/photo.jpg",
                "https://username:password@example.com/photo.jpg", "/api/../../outside.jpg", "https://example.com/\r\ninjected"}) {
            assertThrows(ResponseStatusException.class, () -> controller.create(request(cover)), cover);
        }
        verify(assets, never()).save(any());
    }
}
