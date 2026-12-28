package or.sopt.houme.detection.domain.port.out;

import or.sopt.houme.detection.domain.DetectedItem;
import or.sopt.houme.detection.domain.ImageDetection;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 가구 감지 작업과 감지된 가구 목록의 저장소.
 */
public interface ImageDetectionPort {

    /**
     * 이미지의 감지 작업을 새로 만들어 차지한다(RUNNING, 시도 1회).
     * 이미 다른 요청이 만든 작업이 있으면 빈 값을 돌려준다.
     *
     * <p>유니크 제약 위반을 그 자리에서 확인해야 하므로 즉시 flush 하고, 호출자의 트랜잭션과 분리해서 실행한다.
     */
    Optional<ImageDetection> tryClaimWithFlush(Long generateImageId, String model, LocalDateTime now);

    /**
     * 멈춘 작업(오래된 RUNNING, 시도 횟수 남음)을 다시 차지한다. 조건 확인과 갱신을 한 번에 수행한다.
     *
     * @return 이 호출이 차지했으면 true. 조건에 맞지 않거나 다른 요청이 먼저 차지했으면 false
     */
    boolean reclaimStale(Long generateImageId, LocalDateTime now);

    Optional<ImageDetection> findByGenerateImageId(Long generateImageId);

    /** 도메인 모델의 상태(status, failureReason)를 저장한다. */
    ImageDetection save(ImageDetection detection);

    void saveItems(Long detectionId, List<DetectedItem> items);

    /** 순번(itemIndex) 오름차순. */
    List<DetectedItem> findItemsByDetectionId(Long detectionId);
}
