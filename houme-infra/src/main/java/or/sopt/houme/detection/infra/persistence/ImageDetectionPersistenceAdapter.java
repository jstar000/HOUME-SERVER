package or.sopt.houme.detection.infra.persistence;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import or.sopt.houme.detection.domain.BoundingBox;
import or.sopt.houme.detection.domain.DetectedItem;
import or.sopt.houme.detection.domain.DetectionStatus;
import or.sopt.houme.detection.domain.ImageDetection;
import or.sopt.houme.detection.domain.port.out.ImageDetectionPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class ImageDetectionPersistenceAdapter implements ImageDetectionPort {

    private final ImageDetectionJpaRepository detectionRepository;
    private final DetectedItemJpaRepository itemRepository;

    /**
     * 유니크 제약(generate_image_id)이 "한 이미지에 작업 하나"를 보장한다.
     * 위반 예외가 호출자의 트랜잭션을 롤백 전용으로 만들지 않도록, 호출자 트랜잭션 밖에서 저장한다.
     */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<ImageDetection> tryClaimWithFlush(Long generateImageId, String model, LocalDateTime now) {
        try {
            ImageDetectionJpaEntity saved =
                    detectionRepository.saveAndFlush(ImageDetectionJpaEntity.claim(generateImageId, model, now));
            return Optional.of(toDomain(saved));
        } catch (DataIntegrityViolationException e) {
            log.debug("가구 감지 작업이 이미 존재함: generateImageId={}", generateImageId);
            return Optional.empty();
        }
    }

    @Override
    public boolean reclaimStale(Long generateImageId, LocalDateTime now) {
        int updated = detectionRepository.reclaimStale(
                generateImageId,
                DetectionStatus.RUNNING,
                ImageDetection.staleThreshold(now),
                ImageDetection.MAX_ATTEMPTS,
                now
        );
        return updated == 1;
    }

    @Override
    public Optional<ImageDetection> findByGenerateImageId(Long generateImageId) {
        return detectionRepository.findByGenerateImageId(generateImageId).map(this::toDomain);
    }

    @Override
    public ImageDetection save(ImageDetection detection) {
        ImageDetectionJpaEntity entity = findEntity(detection.getId());
        entity.applyResult(detection.getStatus(), detection.getFailureReason());
        return toDomain(detectionRepository.save(entity));
    }

    @Override
    public void saveItems(Long detectionId, List<DetectedItem> items) {
        ImageDetectionJpaEntity detection = findEntity(detectionId);
        itemRepository.saveAll(items.stream().map(item -> toEntity(detection, item)).toList());
    }

    @Override
    public List<DetectedItem> findItemsByDetectionId(Long detectionId) {
        return itemRepository.findAllByDetectionIdOrderByItemIndexAsc(detectionId).stream()
                .map(this::toDomain)
                .toList();
    }

    private ImageDetectionJpaEntity findEntity(Long detectionId) {
        return detectionRepository.findById(detectionId)
                .orElseThrow(() -> new IllegalStateException("가구 감지 작업을 찾을 수 없습니다. id=" + detectionId));
    }

    private ImageDetection toDomain(ImageDetectionJpaEntity entity) {
        return ImageDetection.reconstitute(
                entity.getId(),
                entity.getGenerateImageId(),
                entity.getStatus(),
                entity.getModel(),
                entity.getAttemptCount(),
                entity.getClaimedAt(),
                entity.getFailureReason()
        );
    }

    private DetectedItem toDomain(DetectedItemJpaEntity entity) {
        return new DetectedItem(
                entity.getId(),
                entity.getItemIndex(),
                entity.getLabel(),
                entity.getFurnitureType(),
                new BoundingBox(entity.getBoxYMin(), entity.getBoxXMin(), entity.getBoxYMax(), entity.getBoxXMax()),
                entity.getDotY(),
                entity.getDotX(),
                parseEmbedding(entity.getCropEmbedding())
        );
    }

    private DetectedItemJpaEntity toEntity(ImageDetectionJpaEntity detection, DetectedItem item) {
        return DetectedItemJpaEntity.builder()
                .detection(detection)
                .itemIndex(item.itemIndex())
                .label(item.label())
                .furnitureType(item.furnitureType())
                .boxYMin(item.box().yMin())
                .boxXMin(item.box().xMin())
                .boxYMax(item.box().yMax())
                .boxXMax(item.box().xMax())
                .dotY(item.dotY())
                .dotX(item.dotX())
                .cropEmbedding(item.cropEmbedding().toString())
                .build();
    }

    /** "[0.1, 0.2]" 형식의 text 를 숫자 목록으로 바꾼다 (다른 임베딩 컬럼과 같은 저장 형식). */
    private static List<Double> parseEmbedding(String raw) {
        String trimmed = raw.strip();
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        if (trimmed.isBlank()) {
            return List.of();
        }
        return Arrays.stream(trimmed.split(","))
                .map(String::trim)
                .map(Double::parseDouble)
                .toList();
    }
}
