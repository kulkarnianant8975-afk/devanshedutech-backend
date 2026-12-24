package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.Exemption;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ExemptionRepository extends JpaRepository<Exemption, String> {

    List<Exemption> findByTestIdIn(Collection<String> testIds);
    List<Exemption> findByUserId(String userId);
    Optional<Exemption> findByTestIdAndUserId(String testId, String userId);
}
