package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.Dataset;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DatasetRepository extends JpaRepository<Dataset, String> {

    List<Dataset> findByCourseIdOrderByNameAscVersionDesc(String courseId);

    List<Dataset> findByCourseIdAndName(String courseId, String name);
}
