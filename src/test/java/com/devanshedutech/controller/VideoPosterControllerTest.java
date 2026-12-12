package com.devanshedutech.controller;

import com.devanshedutech.service.VideoPosterService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.*;
import java.nio.file.*;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VideoPosterControllerTest {
    @TempDir Path media;
    @Test void servesAnonymousPosterAsCacheableJpegWithNosniff() throws Exception {
        var posters = mock(VideoPosterService.class);
        var file = Files.write(media.resolve("poster.jpg"), new byte[]{(byte)255,(byte)216,(byte)255});
        when(posters.poster("test")).thenReturn(Optional.of(file));
        var response = new VideoPosterController(posters).poster("test");
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(MediaType.IMAGE_JPEG, response.getHeaders().getContentType());
        assertTrue(response.getHeaders().getCacheControl().contains("max-age=86400"));
        assertEquals("nosniff", response.getHeaders().getFirst("X-Content-Type-Options"));
        assertEquals(3, response.getBody().contentLength());
    }
    @Test void absentPosterIsAnHonest404() {
        var posters = mock(VideoPosterService.class);
        when(posters.poster("missing")).thenReturn(Optional.empty());
        assertEquals(HttpStatus.NOT_FOUND, new VideoPosterController(posters).poster("missing").getStatusCode());
    }
}
