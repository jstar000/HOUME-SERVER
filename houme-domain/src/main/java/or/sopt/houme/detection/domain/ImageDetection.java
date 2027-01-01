package or.sopt.houme.detection.domain;

import lombok.Getter;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 생성 이미지 한 장에 대한 가구 감지 작업. JPA 어노테이션이 없는 순수 도메인 모델이다.
 *
 * <p>이미지 한 장에 감지 작업은 하나만 존재한다. 작업을 차지(점유)한 요청만 유료 외부 호출을 실행하고,
 * 상태 전이 규칙(RUNNING → DONE/EMPTY/FAILED)과 재시도 가능 조건을 이 모델이 소유한다.
 *
 * <p>시도 횟수(attemptCount)는 "지금 이 작업의 주인이 누구인가"를 가리는 표식으로도 쓴다.
 * 멈춘 줄 알고 다른 요청이 이어받으면 횟수가 올라가므로, 뒤늦게 끝난 이전 시도의 결과는 저장되지 않는다.
 */
@Getter
public class ImageDetection {

    /** 한 이미지에 대해 감지를 시도할 수 있는 최대 횟수. */
    public static final int MAX_ATTEMPTS = 2;
    /** 이 시간보다 오래 RUNNING 이면 작업이 멈춘 것으로 보고 다시 점유할 수 있다. */
    public static final Duration STALE_AFTER = Duration.ofMinutes(2);
    public static final int FAILURE_REASON_MAX_LENGTH = 500;

    private final Long id;
    private final Long generateImageId;
    private DetectionStatus status;
    private final String model;
    private final int attemptCount;
    private final LocalDateTime claimedAt;
    private String failureReason;

    private ImageDetection(Long id, Long generateImageId, DetectionStatus status, String model,
                           int attemptCount, LocalDateTime claimedAt, String failureReason) {
        this.id = id;
        this.generateImageId = generateImageId;
        this.status = status;
        this.model = model;
        this.attemptCount = attemptCount;
        this.claimedAt = claimedAt;
        this.failureReason = failureReason;
    }

    /** 새로 점유한 작업 (아직 영속화 전이므로 id 없음). RUNNING, 시도 1회로 시작한다. */
    public static ImageDetection claim(Long generateImageId, String model, LocalDateTime now) {
        return new ImageDetection(null, generateImageId, DetectionStatus.RUNNING, model, 1, now, null);
    }

    /** 영속 데이터로부터 재구성 (infra 어댑터 전용). */
    public static ImageDetection reconstitute(Long id, Long generateImageId, DetectionStatus status, String model,
                                              int attemptCount, LocalDateTime claimedAt, String failureReason) {
        return new ImageDetection(id, generateImageId, status, model, attemptCount, claimedAt, failureReason);
    }

    /** 이 시각 이전에 점유된 RUNNING 작업은 멈춘 것으로 본다. */
    public static LocalDateTime staleThreshold(LocalDateTime now) {
        return now.minus(STALE_AFTER);
    }

    /** RUNNING → DONE(가구 있음) 또는 EMPTY(가구 없음). */
    public void completeWith(int itemCount) {
        requireRunning();
        this.status = itemCount > 0 ? DetectionStatus.DONE : DetectionStatus.EMPTY;
    }

    /** RUNNING → FAILED. 사유는 NUL 문자를 빼고 컬럼 길이에 맞춰 자른다. */
    public void fail(String reason) {
        requireRunning();
        this.status = DetectionStatus.FAILED;
        this.failureReason = reason == null
                ? null
                : DetectedItem.truncate(DetectedItem.removeNul(reason), FAILURE_REASON_MAX_LENGTH);
    }

    /** 끝난 작업이고, 가구가 DONE 일 때만 하나 이상 있어야 결과로 저장할 수 있다. */
    public void requireSavableWith(List<DetectedItem> items) {
        if (!isFinished()) {
            throw new IllegalStateException("끝나지 않은 감지 작업의 결과는 저장할 수 없습니다. id=" + id);
        }
        if ((status == DetectionStatus.DONE) == items.isEmpty()) {
            throw new IllegalStateException("가구는 DONE 일 때만, 하나 이상 저장할 수 있습니다. status=%s, items=%d"
                    .formatted(status, items.size()));
        }
    }

    /** 멈춘 작업이고 시도 횟수가 남아 있으면 다시 점유할 수 있다. */
    public boolean canBeReclaimed(LocalDateTime now) {
        return isStale(now) && attemptCount < MAX_ATTEMPTS;
    }

    /**
     * 마지막 시도까지 멈춘 작업. 더는 아무도 이어받지 않으므로 RUNNING 으로 남아 있어도 실패로 취급해야 한다.
     */
    public boolean isAbandoned(LocalDateTime now) {
        return isStale(now) && attemptCount >= MAX_ATTEMPTS;
    }

    public boolean isFinished() {
        return status != DetectionStatus.RUNNING;
    }

    private boolean isStale(LocalDateTime now) {
        return status == DetectionStatus.RUNNING && claimedAt.isBefore(staleThreshold(now));
    }

    private void requireRunning() {
        if (status != DetectionStatus.RUNNING) {
            throw new IllegalStateException("RUNNING 상태의 감지 작업만 끝낼 수 있습니다. 현재 상태=" + status);
        }
    }
}
