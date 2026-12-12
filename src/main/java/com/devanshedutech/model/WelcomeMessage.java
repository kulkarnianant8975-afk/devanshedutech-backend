package com.devanshedutech.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

/** Durable first-contact outbox; one template per opted-in lead. */
@Entity
@Table(name="whatsapp_welcome_messages", indexes=@Index(name="idx_welcome_state", columnList="state"))
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class WelcomeMessage {
    @Id private String leadId;
    @Column(nullable=false) private String state;
    @Column(nullable=false) private LocalDateTime createdAt;
    private LocalDateTime completedAt;
    @Column(length=2000) private String detail;
}
