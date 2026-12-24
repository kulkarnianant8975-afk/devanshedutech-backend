package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.PortalNotice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PortalNoticeRepository extends JpaRepository<PortalNotice, String> {

    List<PortalNotice> findTop20ByUserIdOrderByCreatedAtDesc(String userId);
    long countByUserIdAndReadAtIsNull(String userId);
    boolean existsByDedupeKey(String dedupeKey);
    List<PortalNotice> findByUserIdAndReadAtIsNull(String userId);
}
