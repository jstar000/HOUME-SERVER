package or.sopt.houme.detection.infra.persistence;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import or.sopt.houme.detection.domain.BoundingBox;
import or.sopt.houme.detection.domain.DetectedItem;
import or.sopt.houme.detection.domain.DetectionStatus;
import or.sopt.houme.detection.domain.ImageDetection;
import or.sopt.houme.detection.domain.port.out.ImageDetectionPort;
import org.hibernate.Hibernate;
import org.hibernate.exception.ConstraintViolationException;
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

    static final String UNIQUE_GENERATE_IMAGE_CONSTRAINT = "uk_generate_image_detections_generate_image_id";

    private final ImageDetectionJpaRepository detectionRepository;
    private final DetectedItemJpaRepository itemRepository;
    private final EntityManager entityManager;

    /**
     * 유니크 제약(generate_image_id)이 "한 이미지에 작업 하나"를 보장한다.
     * 위반 예외가 호출자의 트랜잭션을 롤백 전용으로 만들지 않도록, 호출자 트랜잭션 밖에서 저장한다.
     */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<ImageDetection> tryClaimWithFlush(Long generateImageId, String model, LocalDateTime now) {
        ImageDetection claimed = ImageDetection.claim(generateImageId, model, now);
        try {
            return Optional.of(toDomain(detectionRepository.saveAndFlush(ImageDetectionJpaEntity.from(claimed))));
        } catch (DataIntegrityViolationException e) {
            // 길이 초과·null 같은 다른 제약 위반도 같은 예외로 오므로, generate_image_id 유니크 제약 위반일 때만 "이미 점유됨"으로 본다.
            if (!isDuplicateGenerateImageConstraintViolation(e)) {
                throw e;
            }
            log.debug("가구 감지 작업이 이미 존재함: generateImageId={}", generateImageId);
            return Optional.empty();
        }
    }

    /**
     * 점유와 마찬가지로 호출자 트랜잭션 밖에서 바로 커밋한다.
     * 호출자가 롤백해 시도 횟수 증가가 사라지면 최대 시도 횟수 제한이 깨지기 때문이다.
     */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<ImageDetection> reclaimStale(Long generateImageId, String model, LocalDateTime now) {
        int updated = detectionRepository.reclaimStale(
                generateImageId,
                model,
                DetectionStatus.RUNNING,
                ImageDetection.staleThreshold(now),
                ImageDetection.MAX_ATTEMPTS,
                now
        );
        if (updated == 0) {
            return Optional.empty();
        }
        // 이미 로드된 감지 엔티티가 있으면 UPDATE 이전 값을 돌려주므로, 그 엔티티만 떼어 내고 다시 읽는다.
        detectionRepository.findByGenerateImageId(generateImageId).ifPresent(entityManager::detach);
        return findByGenerateImageId(generateImageId);
    }

    @Override
    public Optional<ImageDetection> findByGenerateImageId(Long generateImageId) {
        return detectionRepository.findByGenerateImageId(generateImageId).map(this::toDomain);
    }

    @Override
    @Transactional
    public boolean saveResultIfOwner(ImageDetection detection, List<DetectedItem> items, LocalDateTime now) {
        if (!detection.isFinished()) {
            throw new IllegalStateException("끝나지 않은 감지 작업의 결과는 저장할 수 없습니다. id=" + detection.getId());
        }
        if ((detection.getStatus() == DetectionStatus.DONE) == items.isEmpty()) {
            throw new IllegalStateException("가구는 DONE 일 때만, 하나 이상 저장할 수 있습니다. status=%s, items=%d"
                    .formatted(detection.getStatus(), items.size()));
        }

        int updated = detectionRepository.finishIfOwner(
                detection.getId(),
                detection.getAttemptCount(),
                DetectionStatus.RUNNING,
                detection.getStatus(),
                detection.getFailureReason(),
                now
        );
        if (updated == 0) {
            log.info("이미 끝났거나 다른 요청이 이어받은 가구 감지 작업이라 결과를 버림: detectionId={}, attemptCount={}",
                    detection.getId(), detection.getAttemptCount());
            return false;
        }

        ImageDetectionJpaEntity owner = detectionRepository.getReferenceById(detection.getId());
        // 벌크 UPDATE 는 영속성 컨텍스트를 비우지 않으므로, 이미 로드된 감지 엔티티만 새로고침해 같은 트랜잭션의 stale 조회를 막는다.
        if (Hibernate.isInitialized(owner)) {
            entityManager.refresh(owner);
        }
        itemRepository.saveAll(items.stream().map(item -> toEntity(owner, item)).toList());
        return true;
    }

    private boolean isDuplicateGenerateImageConstraintViolation(DataIntegrityViolationException exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof ConstraintViolationException constraintViolationException) {
                return UNIQUE_GENERATE_IMAGE_CONSTRAINT.equals(constraintViolationException.getConstraintName());
            }
            current = current.getCause();
        }
        return false;
    }

    @Override
    public List<DetectedItem> findItemsByDetectionId(Long detectionId) {
        return itemRepository.findAllByDetectionIdOrderByItemIndexAsc(detectionId).stream()
                .map(this::toDomain)
                .toList();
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
