package com.devanshedutech.controller;

import com.devanshedutech.repository.AssetRepository;
import com.devanshedutech.repository.BrochureChunkRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.web.multipart.MultipartFile;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(AssetUploadAuthorizationTest.Config.class)
class AssetUploadAuthorizationTest {
    @Configuration
    @EnableMethodSecurity
    static class Config {
        @Bean AssetController assets() {
            return new AssetController(mock(AssetRepository.class), mock(BrochureChunkRepository.class));
        }
    }
    @Autowired AssetController controller;

    @Test
    @WithMockUser(authorities = "PERM_LEAD_VIEW_ALL")
    void viewingLeadsDoesNotGrantUploadRights() {
        MultipartFile file = mock(MultipartFile.class);
        assertThrows(AccessDeniedException.class, () -> controller.upload(file, "Photo", "IMAGE", null));
        verifyNoInteractions(file);
    }
}
