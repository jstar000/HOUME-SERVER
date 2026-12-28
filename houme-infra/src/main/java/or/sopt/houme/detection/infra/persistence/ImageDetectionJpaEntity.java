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
import or.sopt.houme.global.entity.BaseEntity;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "generate_image_detections",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_generate_image_detections_generate_image_id",
                columnNames = "generate_image_id"
        )
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ImageDetectionJpaEntity extends BaseEntity {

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

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    private ImageDetectionJpaEntity(Long generateImageId, String model, LocalDateTime claimedAt) {
        this.generateImageId = generateImageId;
        this.model = model;
        this.status = DetectionStatus.RUNNING;
        this.attemptCount = 1;
        this.claimedAt = claimedAt;
    }

    public static ImageDetectionJpaEntity claim(Long generateImageId, String model, LocalDateTime now) {
        return new ImageDetectionJpaEntity(generateImageId, model, now);
    }

    public void applyResult(DetectionStatus status, String failureReason) {
        this.status = status;
        this.failureReason = failureReason;
    }
}
