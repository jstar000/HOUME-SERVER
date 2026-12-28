package or.sopt.houme.detection.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageDetectionTest {

    private static final LocalDateTime CLAIMED_AT = LocalDateTime.of(2026, 12, 29, 9, 0);

    @Test
    @DisplayName("가구가 1개 이상이면 DONE 으로 끝난다")
    void completesAsDoneWhenItemsExist() {
        ImageDetection detection = running(1);

        detection.completeWith(3);

        assertThat(detection.getStatus()).isEqualTo(DetectionStatus.DONE);
        assertThat(detection.isFinished()).isTrue();
    }

    @Test
    @DisplayName("가구를 하나도 못 찾으면 EMPTY 로 끝난다")
    void completesAsEmptyWhenNoItems() {
        ImageDetection detection = running(1);

        detection.completeWith(0);

        assertThat(detection.getStatus()).isEqualTo(DetectionStatus.EMPTY);
    }

    @Test
    @DisplayName("실패하면 FAILED 가 되고 사유를 남긴다")
    void failsWithReason() {
        ImageDetection detection = running(1);

        detection.fail("GEMINI_TIMEOUT");

        assertThat(detection.getStatus()).isEqualTo(DetectionStatus.FAILED);
        assertThat(detection.getFailureReason()).isEqualTo("GEMINI_TIMEOUT");
    }

    @Test
    @DisplayName("이미 끝난 작업은 다시 끝낼 수 없다")
    void cannotFinishTwice() {
        ImageDetection detection = running(1);
        detection.completeWith(2);

        assertThatThrownBy(() -> detection.fail("LATE"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> detection.completeWith(1))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("2분 넘게 RUNNING 이고 시도 횟수가 남았으면 다시 점유할 수 있다")
    void canBeReclaimedWhenStale() {
        ImageDetection detection = running(1);

        assertThat(detection.canBeReclaimed(CLAIMED_AT.plusMinutes(2).plusSeconds(1))).isTrue();
    }

    @Test
    @DisplayName("2분이 지나지 않았으면 다시 점유할 수 없다")
    void cannotBeReclaimedBeforeStale() {
        ImageDetection detection = running(1);

        assertThat(detection.canBeReclaimed(CLAIMED_AT.plusMinutes(2))).isFalse();
    }

    @Test
    @DisplayName("최대 시도 횟수에 도달했으면 다시 점유할 수 없다")
    void cannotBeReclaimedAfterMaxAttempts() {
        ImageDetection detection = running(ImageDetection.MAX_ATTEMPTS);

        assertThat(detection.canBeReclaimed(CLAIMED_AT.plusMinutes(10))).isFalse();
    }

    @Test
    @DisplayName("끝난 작업은 오래됐어도 다시 점유할 수 없다")
    void cannotBeReclaimedWhenFinished() {
        ImageDetection detection = running(1);
        detection.completeWith(1);

        assertThat(detection.canBeReclaimed(CLAIMED_AT.plusMinutes(10))).isFalse();
    }

    private ImageDetection running(int attemptCount) {
        return ImageDetection.reconstitute(1L, 100L, DetectionStatus.RUNNING, "gemini-3.5-flash-lite",
                attemptCount, CLAIMED_AT, null);
    }
}
