package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.CameraPhoto;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CameraPhotoRepository extends JpaRepository<CameraPhoto, String> {
    List<CameraPhoto> findByAttemptIdOrderByTakenAtAsc(String attemptId);
    List<CameraPhoto> findByAttemptIdIn(Collection<String> attemptIds);
    Optional<CameraPhoto> findFirstByAttemptIdOrderByTakenAtDesc(String attemptId);
    long countByAttemptId(String attemptId);
    List<CameraPhoto> findByTakenAtBefore(Instant before);
}
