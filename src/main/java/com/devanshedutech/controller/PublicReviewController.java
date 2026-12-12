package com.devanshedutech.controller;

import com.devanshedutech.model.Asset;
import com.devanshedutech.model.Review;
import com.devanshedutech.service.VideoPosterService;
import com.devanshedutech.repository.AssetRepository;
import com.devanshedutech.repository.ReviewRepository;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The student reviews shown on the public website.
 *
 * <p>Unauthenticated, because it feeds a marketing page anybody can open. That makes what it
 * returns the whole question, and the rule is narrow: a review appears only once somebody has
 * published it, and a video from the library only if it is active and explicitly marked for the
 * website. The library also holds fee sheets and internal notes.</p>
 *
 * <p>Two sources, on purpose. Reviews are the rich ones — a name, a photograph, what the student
 * actually wrote. Videos marked in the Media Library predate that and keep working, so nothing
 * anybody already published disappears the day this shipped.</p>
 */
@RestController
@RequestMapping("/api/public/reviews")
@RequiredArgsConstructor
public class PublicReviewController {

    private final ReviewRepository reviews;
    private final AssetRepository assets;

    // @Data with all-final fields and @Builder is a Lombok collision waiting to happen — the
    // first generates a required-args constructor, the second wants to generate the same one.
    // The rest of the codebase uses this quartet on mutable fields; matching it avoids finding
    // out which of them wins.
    @Data
    @Builder
    @lombok.NoArgsConstructor
    @lombok.AllArgsConstructor
    public static class ReviewDTO {
        private String id;
        private String name;
        private String course;
        /** What the student wrote. Null for a video-only review. */
        private String text;
        private String imageUrl;
        /** Where the video is served from. Null for a written review. */
        private String videoUrl;
        private Integer rating;
    }

    @GetMapping
    public List<ReviewDTO> list() {
        List<ReviewDTO> out = new ArrayList<>();
        List<Asset> library = assets.findAll();
        Map<String, Asset> activeUploads = library.stream()
                .filter(Asset::isActive)
                .filter(VideoPosterService::isUploadedVideo)
                .collect(java.util.stream.Collectors.toMap(Asset::getUrl, a -> a, (first, second) -> first));

        for (Review r : reviews.findByPublishedTrueOrderBySortOrderAscCreatedAtDesc()) {
            out.add(ReviewDTO.builder()
                    .id(r.getId())
                    .name(r.getStudentName())
                    .course(r.getCourseName())
                    .text(r.getReviewText())
                    .imageUrl(reviewImage(r, activeUploads))
                    .videoUrl(r.getVideoUrl())
                    .rating(r.getRating())
                    .build());
        }

        // The older path. A video marked for the website in the Media Library still shows, as a
        // review with no words — which is what it always was.
        library.stream()
                .filter(Asset::isShowOnWebsite)
                .filter(Asset::isActive)
                .filter(a -> "VIDEO".equals(a.getType()))
                .sorted(java.util.Comparator.comparing(Asset::getName))
                // The plain download path, not the tracked one. A tracked link counts an open
                // against a specific lead, and a stranger browsing the website is not a lead —
                // attributing their view to whoever was sent that video would be a lie in the
                // one number a counsellor trusts.
                .forEach(a -> out.add(ReviewDTO.builder()
                        .id(a.getId())
                        .name(a.getName())
                        .imageUrl(a.getCoverUrl() != null ? a.getCoverUrl()
                                : VideoPosterService.isUploadedVideo(a) ? VideoPosterService.posterUrl(a.getId()) : null)
                        .videoUrl(publicVideoUrl(a))
                        .build()));

        return out;
    }

    private static String reviewImage(Review review, Map<String, Asset> activeUploads) {
        if (review.getImageUrl() != null && !review.getImageUrl().isBlank()) return review.getImageUrl();
        String url = review.getVideoUrl();
        Asset selectedVideo = activeUploads.get(url);
        if (selectedVideo != null && selectedVideo.getCoverUrl() != null && !selectedVideo.getCoverUrl().isBlank()) {
            return selectedVideo.getCoverUrl();
        }
        if (url != null) {
            var matcher = java.util.regex.Pattern.compile("^/api/assets/([a-fA-F0-9-]{36})/download$").matcher(url);
            if (matcher.matches()) return VideoPosterService.posterUrl(matcher.group(1));
        }
        return null;
    }

    private static String publicVideoUrl(Asset asset) {
        String url = asset.getUrl();
        // A Drive/YouTube URL is hosted elsewhere; this application has no file to download.
        // Keep it intact so the browser can choose that provider's player.
        if (url != null && (url.startsWith("https://") || url.startsWith("http://"))) return url;
        return "/api/assets/" + asset.getId() + "/download";
    }
}
