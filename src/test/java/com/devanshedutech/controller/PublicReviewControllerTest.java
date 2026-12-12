package com.devanshedutech.controller;

import com.devanshedutech.model.*;
import com.devanshedutech.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PublicReviewControllerTest {
    private static final String ID = "99cbdcc8-0822-4f89-84dd-696924569acc";
    private ReviewRepository reviews;
    private AssetRepository assets;
    private PublicReviewController controller;
    @BeforeEach void setUp() {
        reviews = mock(ReviewRepository.class);
        assets = mock(AssetRepository.class);
        controller = new PublicReviewController(reviews, assets);
        when(reviews.findByPublishedTrueOrderBySortOrderAscCreatedAtDesc()).thenReturn(List.of());
    }
    private Asset video(String url) {
        return Asset.builder().id(ID).name("Student story").type("VIDEO")
                .url(url).active(true).showOnWebsite(true).build();
    }
    @Test void uploadedVideoKeepsDownloadAndGetsAutomaticPoster() {
        when(assets.findAll()).thenReturn(List.of(video("/api/assets/" + ID + "/download")));
        var review = controller.list().get(0);
        assertEquals("/api/assets/" + ID + "/download", review.getVideoUrl());
        assertEquals("/api/public/assets/" + ID + "/poster", review.getImageUrl());
    }
    @Test void driveVideoKeepsOriginalProviderUrlAndExplicitCover() {
        String drive = "https://drive.google.com/file/d/drive-file-123/view?usp=sharing&resourcekey=abc";
        Asset video = video(drive);
        video.setCoverUrl("/api/public/images/student.jpg");
        when(assets.findAll()).thenReturn(List.of(video));
        var review = controller.list().get(0);
        assertEquals(drive, review.getVideoUrl());
        assertEquals("/api/public/images/student.jpg", review.getImageUrl());
    }
    @Test void externalVideoDoesNotGetNonexistentInternalPosterOrDownload() {
        when(assets.findAll()).thenReturn(List.of(video("https://drive.google.com/file/d/drive-file/view")));
        var review = controller.list().get(0);
        assertNull(review.getImageUrl());
        assertTrue(review.getVideoUrl().startsWith("https://drive.google.com/"));
    }
    @Test void explicitReviewWithoutPhotoUsesUploadedVideoPosterOnlyForNativeUrl() {
        when(reviews.findByPublishedTrueOrderBySortOrderAscCreatedAtDesc()).thenReturn(List.of(
                Review.builder().id("native").studentName("Student A").videoUrl("/api/assets/" + ID + "/download").build(),
                Review.builder().id("drive").studentName("Student B").videoUrl("https://drive.google.com/file/d/test/view").build(),
                Review.builder().id("covered").studentName("Student C").videoUrl("/api/assets/" + ID + "/download")
                        .imageUrl("https://images.example.com/student.jpg").build()));
        var result = controller.list();
        assertEquals("/api/public/assets/" + ID + "/poster", result.get(0).getImageUrl());
        assertNull(result.get(1).getImageUrl());
        assertEquals("https://images.example.com/student.jpg", result.get(2).getImageUrl());
    }
    @Test void inactiveAndUnpublishedLibraryItemsStayHidden() {
        Asset retired = video("/api/assets/" + ID + "/download"); retired.setActive(false);
        Asset privateVideo = video("https://example.com/private.mp4"); privateVideo.setShowOnWebsite(false);
        Asset photo = video("https://example.com/photo.jpg"); photo.setType("IMAGE");
        when(assets.findAll()).thenReturn(List.of(retired, privateVideo, photo));
        assertTrue(controller.list().isEmpty());
    }
    @Test void explicitReviewInheritsLibraryCoverButOwnImageWins() {
        String nativeUrl = "/api/assets/" + ID + "/download";
        Asset libraryVideo = video(nativeUrl);
        libraryVideo.setCoverUrl("/api/public/images/library-cover.jpg");
        libraryVideo.setShowOnWebsite(false); // Selected by a published review, not separately published.
        when(assets.findAll()).thenReturn(List.of(libraryVideo));
        when(reviews.findByPublishedTrueOrderBySortOrderAscCreatedAtDesc()).thenReturn(List.of(
                Review.builder().id("inherited").studentName("Student A").videoUrl(nativeUrl).build(),
                Review.builder().id("own").studentName("Student B").videoUrl(nativeUrl)
                        .imageUrl("/api/public/images/personal-photo.jpg").build()));
        var result = controller.list();
        assertEquals("/api/public/images/library-cover.jpg", result.get(0).getImageUrl());
        assertEquals("/api/public/images/personal-photo.jpg", result.get(1).getImageUrl());
        verify(assets, times(1)).findAll();
        verify(assets, never()).findById(anyString());
    }

    @Test void retiredLibraryCoverIsNotInheritedByPublishedReview() {
        String nativeUrl = "/api/assets/" + ID + "/download";
        Asset retired = video(nativeUrl);
        retired.setCoverUrl("/api/public/images/retired-cover.jpg"); retired.setActive(false);
        when(assets.findAll()).thenReturn(List.of(retired));
        when(reviews.findByPublishedTrueOrderBySortOrderAscCreatedAtDesc()).thenReturn(List.of(
                Review.builder().id("review").studentName("Student").videoUrl(nativeUrl).build()));
        assertEquals("/api/public/assets/" + ID + "/poster", controller.list().get(0).getImageUrl());
    }

}
