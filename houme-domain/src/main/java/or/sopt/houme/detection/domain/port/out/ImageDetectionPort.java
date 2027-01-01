package or.sopt.houme.detection.domain.port.out;

import or.sopt.houme.detection.domain.DetectedItem;
import or.sopt.houme.detection.domain.ImageDetection;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 가구 감지 작업과 감지된 가구 목록의 저장소.
 *
 * <p>점유({@link #tryClaimWithFlush}, {@link #reclaimStale})는 호출자의 트랜잭션과 무관하게 즉시 커밋된다.
 * 점유한 쪽이 곧바로 유료 외부 호출을 시작하므로, 호출자가 나중에 롤백하더라도 점유 기록은 남아야 하기 때문이다.
 */
public interface ImageDetectionPort {

    /**
     * 이미지의 감지 작업을 새로 만들어 차지한다(RUNNING, 시도 1회).
     * 이미 다른 요청이 만든 작업이 있으면 빈 값을 돌려준다.
     *
     * <p>유니크 제약 위반을 그 자리에서 확인해야 하므로 즉시 flush 한다.
     * 호출자가 이미 DB 커넥션을 잡은 트랜잭션 안에서 부르면 커넥션이 하나 더 필요해
     * 동시 요청이 몰릴 때 풀이 고갈될 수 있으므로, 트랜잭션 밖에서 호출한다.
     */
    Optional<ImageDetection> tryClaimWithFlush(Long generateImageId, String model, LocalDateTime now);

    /**
     * 멈춘 작업(오래된 RUNNING, 시도 횟수 남음)을 다시 차지한다. 조건 확인과 갱신을 한 번에 수행한다.
     *
     * <p>호출자가 이미 DB 커넥션을 잡은 트랜잭션 안에서 부르면 커넥션이 하나 더 필요해
     * 동시 요청이 몰릴 때 풀이 고갈될 수 있으므로, 트랜잭션 밖에서 호출한다.
     *
     * @param model 이번 시도에서 쓸 모델. 첫 시도와 다를 수 있으므로 작업에 다시 기록한다
     * @return 이 호출이 차지했으면 시도 횟수가 올라간 작업. 조건에 맞지 않거나 다른 요청이 먼저 차지했으면 빈 값
     */
    Optional<ImageDetection> reclaimStale(Long generateImageId, String model, LocalDateTime now);

    Optional<ImageDetection> findByGenerateImageId(Long generateImageId);

    /**
     * 끝난 작업의 상태와 감지된 가구를 한 트랜잭션으로 저장한다.
     * 이 작업을 아직 차지하고 있을 때만(RUNNING 이고 시도 횟수가 같을 때만) 저장한다.
     *
     * @param detection completeWith/fail 로 끝낸 작업
     * @param items     DONE 이면 하나 이상, 그 밖의 상태에서는 빈 목록
     * @return 저장했으면 true. 그사이 다른 요청이 이어받았거나 이미 끝난 작업이면 아무것도 저장하지 않고 false
     */
    boolean saveResultIfOwner(ImageDetection detection, List<DetectedItem> items, LocalDateTime now);

    /** 순번(itemIndex) 오름차순. */
    List<DetectedItem> findItemsByDetectionId(Long detectionId);
}
