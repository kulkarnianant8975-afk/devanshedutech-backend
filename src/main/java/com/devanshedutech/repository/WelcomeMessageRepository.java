package com.devanshedutech.repository;
import com.devanshedutech.model.WelcomeMessage;
import org.springframework.data.jpa.repository.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface WelcomeMessageRepository extends JpaRepository<WelcomeMessage,String> {
    List<WelcomeMessage> findTop10ByStateOrderByCreatedAtAsc(String state);
    long countByState(String state);
    @Modifying @Transactional
    @Query("update WelcomeMessage w set w.state='SENDING' where w.leadId=:id and w.state='QUEUED'")
    int claim(@Param("id") String id);
}
