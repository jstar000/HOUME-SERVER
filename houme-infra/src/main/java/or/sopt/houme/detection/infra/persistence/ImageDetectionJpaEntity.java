package or.sopt.houme.detection.infra.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import or.sopt.houme.detection.domain.DetectionStatus;
import or.sopt.houme.detection.domain.ImageDetection;
import or.sopt.houme.global.entity.BaseEntity;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "generate_image_detections",
        uniqueConstraints = @UniqueConstraint(
                name = ImageDetectionJpaEntity.UNIQUE_GENERATE_IMAGE_CONSTRAINT,
                columnNames = "generate_image_id"
        )
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ImageDetectionJpaEntity extends BaseEntity {

    static final String UNIQUE_GENERATE_IMAGE_CONSTRAINT = "uk_generate_image_detections_generate_image_id";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** generate_images.id. 다른 도메인이므로 JPA 연관 없이 Long 으로만 참조한다. */
    @Column(name = "generate_image_id", nullable = false)
    private Long generateImageId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DetectionStatus status;

    @Column(nullable = false, length = 100)
    private String model;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    /** 마지막으로 점유한 시각. 멈춘 작업 판정에 쓴다(감사 필드 updatedAt 과 별개로 직접 기록). */
    @Column(name = "claimed_at", nullable = false)
    private LocalDateTime claimedAt;

    @Column(name = "failure_reason", length = ImageDetection.FAILURE_REASON_MAX_LENGTH)
    private String failureReason;

    private ImageDetectionJpaEntity(Long generateImageId, DetectionStatus status, String model,
                                    int attemptCount, LocalDateTime claimedAt, String failureReason) {
        this.generateImageId = generateImageId;
        this.status = status;
        this.model = model;
        this.attemptCount = attemptCount;
        this.claimedAt = claimedAt;
        this.failureReason = failureReason;
    }

    /** 아직 저장되지 않은 도메인 모델을 새 행으로 옮긴다. */
    public static ImageDetectionJpaEntity from(ImageDetection detection) {
        return new ImageDetectionJpaEntity(
                detection.getGenerateImageId(),
                detection.getStatus(),
                detection.getModel(),
                detection.getAttemptCount(),
                detection.getClaimedAt(),
                detection.getFailureReason()
        );
    }
}
