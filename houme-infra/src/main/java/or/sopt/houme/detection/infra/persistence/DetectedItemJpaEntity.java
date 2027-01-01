package or.sopt.houme.detection.infra.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import or.sopt.houme.detection.domain.DetectedItem;
import or.sopt.houme.global.entity.BaseEntity;

@Entity
@Table(
        name = "generate_image_detected_items",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_generate_image_detected_items_detection_item_index",
                columnNames = {"detection_id", "item_index"}
        )
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DetectedItemJpaEntity extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "detection_id", nullable = false)
    private ImageDetectionJpaEntity detection;

    @Column(name = "item_index", nullable = false)
    private int itemIndex;

    @Column(nullable = false, length = DetectedItem.LABEL_MAX_LENGTH)
    private String label;

    @Column(name = "furniture_type", length = DetectedItem.FURNITURE_TYPE_MAX_LENGTH)
    private String furnitureType;

    @Column(name = "box_y_min", nullable = false)
    private int boxYMin;

    @Column(name = "box_x_min", nullable = false)
    private int boxXMin;

    @Column(name = "box_y_max", nullable = false)
    private int boxYMax;

    @Column(name = "box_x_max", nullable = false)
    private int boxXMax;

    @Column(name = "dot_y", nullable = false)
    private int dotY;

    @Column(name = "dot_x", nullable = false)
    private int dotX;

    /** 조각 사진 임베딩. 다른 임베딩 컬럼과 같이 "[0.1, 0.2, ...]" 형식의 text 로 저장한다. */
    @Column(name = "crop_embedding", columnDefinition = "text", nullable = false)
    private String cropEmbedding;

    @Builder
    private DetectedItemJpaEntity(ImageDetectionJpaEntity detection, int itemIndex, String label, String furnitureType,
                                  int boxYMin, int boxXMin, int boxYMax, int boxXMax,
                                  int dotY, int dotX, String cropEmbedding) {
        this.detection = detection;
        this.itemIndex = itemIndex;
        this.label = label;
        this.furnitureType = furnitureType;
        this.boxYMin = boxYMin;
        this.boxXMin = boxXMin;
        this.boxYMax = boxYMax;
        this.boxXMax = boxXMax;
        this.dotY = dotY;
        this.dotX = dotX;
        this.cropEmbedding = cropEmbedding;
    }
}
