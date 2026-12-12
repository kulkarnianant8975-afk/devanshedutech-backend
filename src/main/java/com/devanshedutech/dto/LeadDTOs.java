package com.devanshedutech.dto;

import com.devanshedutech.model.crm.ActivityType;
import com.devanshedutech.model.crm.Direction;
import com.devanshedutech.model.crm.Grade;
import com.devanshedutech.model.crm.LeadSource;
import com.devanshedutech.model.crm.LostReason;
import com.devanshedutech.model.crm.OutcomeCode;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.model.crm.StudentBackground;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public class LeadDTOs {

    /**
     * Public capture payload. The original six fields are unchanged so the website forms keep
     * working; the attribution fields are optional and filled in by the site, the chatbot or an
     * integration. Without them the playbook's headline question — which source actually
     * produces admissions — cannot be answered at all.
     */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class LeadRequest {
        private Boolean whatsappConsent;
        private String fullName;
        private String email;
        private String mobileNumber;
        private String education;
        private String cityName;
        private String courseInterested;

        private String source;
        private String sourceDetail;
        private String background;
        private String utmSource;
        private String utmMedium;
        private String utmCampaign;
        private String referrerUrl;
        private String notes;
        private String referredById;
    }

    /** Kept so the existing frontend call keeps working; it now moves the stage. */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class LeadStatusUpdate {
        private String status;
    }

    /** Partial update from the pipeline. Any field left null is left alone. */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class LeadPatchRequest {
        /** The student's own details. A name mistyped at the counter was permanent before this. */
        private String fullName;
        private String mobileNumber;
        private String email;
        private String cityName;

        private Grade grade;
        private Stage stage;
        private LeadSource source;
        private StudentBackground background;
        private String sourceDetail;
        private String assignedToId;
        private Boolean clearOwner;
        private LocalDate nextTouchOn;
        private String nextTouchNote;
        private String notes;
        private String courseInterested;
        private String batchId;
        private String batchName;
        private String feePlan;
        private String paymentStatus;

        private LostReason lostReason;
        private String lostNote;
        /** Why the change was made, recorded on the timeline. */
        private String reason;
    }

    /** One follow-up, as it appears in the cross-lead activity log. */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class ContactLogResponse {
        private String id;
        private String leadId;
        private String studentName;
        private String course;
        private String type;
        private String outcomeLabel;
        /** What the student actually said, when the counsellor wrote it down. */
        private String note;
        private String counsellor;
        private LocalDateTime at;
        /** Where this student goes next, so the log shows follow-ups that were left unbooked. */
        private LocalDate nextTouchOn;
    }

    /** Recording what happened on a contact — the most-used write in the CRM. */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class OutcomeRequest {
        private OutcomeCode outcome;
        private String note;
        private LostReason lostReason;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class ActivityRequest {
        private ActivityType type;
        private Direction direction;
        private String summary;
        private String detail;
    }

    /** The message as the counsellor edited it, and which attachments to include. */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class SendPackRequest {
        private String message;
        private List<String> assets;
    }

    /** Which attachments the counsellor actually included. */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class SentPackRequest {
        private List<String> assets;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class InboundRequest {
        private String text;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class LeadResponse {
        private String id;
        private String fullName;
        private String email;
        private String mobileNumber;
        private String education;
        private String cityName;
        private String courseInterested;
        private String status;          // legacy label, mirrors stage
        private LocalDateTime createdAt;

        private Stage stage;
        private String stageLabel;
        private Grade grade;
        private String gradeLabel;
        private LeadSource source;
        private String sourceLabel;
        private String sourceDetail;
        /**
         * Which advertisement actually produced this student.
         *
         * <p>Captured since attribution was added but never shown, so a counsellor opening a
         * lead could see it came from the website and not which campaign paid for it — which
         * is the half that decides where the next month's budget goes.</p>
         */
        private String utmSource;
        private String utmMedium;
        private String utmCampaign;
        private StudentBackground background;
        private String backgroundLabel;

        private String assignedToId;
        private String assignedToName;

        private LocalDate nextTouchOn;
        private String nextTouchNote;
        private Integer daysOverdue;
        private boolean blankNextTouch;

        private LocalDateTime lastTouchAt;
        private String lastTouchNote;
        private LocalDateTime firstRespondedAt;
        private Long firstResponseMinutes;
        private LocalDateTime lastInboundAt;
        private Integer callAttempts;

        private Integer ladderStep;
        private Integer ladderTotal;
        private LocalDate ladderPausedUntil;
        private String ladderPauseReason;
        private String ladderCurrentTitle;

        private String batchId;
        private String batchName;
        private String feePlan;
        private String paymentStatus;

        private LostReason lostReason;
        private String lostNote;
        /** Set when a lead decayed to lost without ever really being worked. */
        private Boolean lostUnworked;
        private Boolean updatesOnly;
        private Boolean optedOut;
        private Boolean aiPaused;
        private String notes;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class ActivityResponse {
        private String id;
        private ActivityType type;
        private String typeLabel;
        private OutcomeCode outcome;
        private String outcomeLabel;
        private Direction direction;
        private String summary;
        private String detail;
        private String createdByName;
        private LocalDateTime createdAt;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class LeadDetailResponse {
        private LeadResponse lead;
        private List<ActivityResponse> activities;
        /** The lead's whole lane, so a counsellor can see what is coming, not just what is due. */
        private List<LadderStepResponse> ladder;
        /** What this student has actually opened. Empty until something tracked is sent. */
        private List<AssetOpenResponse> opens;
    }

    /**
     * How often a student came back to something that was sent to them.
     *
     * <p>Repeated opens are the strongest signal available without asking: someone reading the
     * fee sheet three times is deciding, and a counsellor could not previously know that.</p>
     */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class AssetOpenResponse {
        private String assetKey;
        private String assetName;
        private Integer opens;
        private java.time.LocalDateTime firstOpenedAt;
        private java.time.LocalDateTime lastOpenedAt;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class LadderStepResponse {
        private String id;
        private Grade grade;
        private Integer stepNo;
        private Integer dayOffset;
        private String title;
        private String action;
        private Boolean autoSend;
        private Boolean active;
        /** True for steps this lead has already passed. Null outside a lead's context. */
        private Boolean reached;
    }

    /** Retuning a ladder step. Any field left null is left alone. */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class LadderStepRequest {
        private Integer dayOffset;
        private String title;
        private String action;
        private Boolean active;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class PauseRequest {
        private LocalDate until;
        private String reason;
    }

    /** The counsellor's daily queues, assembled server-side so the client makes one call. */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class MyDayResponse {
        private List<LeadResponse> awaitingFirstReply;
        private List<LeadResponse> overdue;
        private List<LeadResponse> dueToday;
        private List<LeadResponse> blankNextTouch;
        private long awaitingCount;
        private long overdueCount;
        private long dueTodayCount;
        private long blankNextTouchCount;
    }

    /** One column of the pipeline board. */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class BoardColumn {
        private Stage stage;
        private String label;
        /** Every lead at this stage, up to the cap. */
        private List<LeadResponse> leads;
        /** How many are really there, so a truncated column says so rather than lying. */
        private long total;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class BoardResponse {
        private List<BoardColumn> columns;
        private int columnLimit;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class PageResponse<T> {
        private List<T> items;
        private long total;
        private int page;
        private int size;
        private int totalPages;
    }

    /** Result of a public capture, so the site knows a repeat enquiry was recognised. */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class CaptureResponse {
        private String id;
        private String fullName;
        private boolean duplicate;
        private String message;
    }

    /** Enum vocabularies, so the client never hardcodes a list that can drift from the server. */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class OptionsResponse {
        private List<Option> stages;
        private List<Option> grades;
        private List<Option> sources;
        private List<Option> backgrounds;
        private List<Option> outcomes;
        private List<Option> lostReasons;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class Option {
        private String value;
        private String label;
        private String hint;
    }
}
