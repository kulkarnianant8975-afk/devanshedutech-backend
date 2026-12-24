package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.Bookmark;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BookmarkRepository extends JpaRepository<Bookmark, String> {

    List<Bookmark> findByUserIdOrderByCreatedAtDesc(String userId);
    Optional<Bookmark> findByUserIdAndQuestionId(String userId, String questionId);
}
