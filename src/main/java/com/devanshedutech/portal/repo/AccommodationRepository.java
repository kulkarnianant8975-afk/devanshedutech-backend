package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.Accommodation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AccommodationRepository extends JpaRepository<Accommodation, String> {

    List<Accommodation> findByUserId(String userId);
    void deleteByUserId(String userId);
}
