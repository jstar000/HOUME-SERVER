package or.sopt.houme.detection.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("가구 감지 작업의 상태 전이와 재점유 규칙")
class ImageDetectionTest {

    private static final LocalDateTime CLAIMED_AT = LocalDateTime.of(2026, 12, 29, 9, 0);

    @Test
    @DisplayName("새로 점유한 작업은 RUNNING, 시도 1회로 시작한다")
    void claimStartsRunningWithFirstAttempt() {
        ImageDetection detection = ImageDetection.claim(100L, "gemini-3.5-flash-lite", CLAIMED_AT);

        assertThat(detection.getId()).isNull();
        assertThat(detection.getGenerateImageId()).isEqualTo(100L);
        assertThat(detection.getStatus()).isEqualTo(DetectionStatus.RUNNING);
        assertThat(detection.getAttemptCount()).isEqualTo(1);
        assertThat(detection.getClaimedAt()).isEqualTo(CLAIMED_AT);
        assertThat(detection.isFinished()).isFalse();
    }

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
    @DisplayName("실패 사유가 컬럼 길이보다 길면 잘라서 남긴다")
    void truncatesLongFailureReason() {
        ImageDetection detection = running(1);

        detection.fail("x".repeat(ImageDetection.FAILURE_REASON_MAX_LENGTH + 100));

        assertThat(detection.getFailureReason()).hasSize(ImageDetection.FAILURE_REASON_MAX_LENGTH);
    }

    @Test
    @DisplayName("PostgreSQL 이 저장하지 못하는 NUL 문자는 실패 사유에서 뺀다")
    void removesNulFromFailureReason() {
        ImageDetection detection = running(1);

        detection.fail("bad\0 response");

        assertThat(detection.getFailureReason()).isEqualTo("bad response");
    }

    @Test
    @DisplayName("끝나지 않았거나, DONE 인데 가구가 없거나, DONE 이 아닌데 가구가 있으면 결과로 저장할 수 없다")
    void requiresItemsToMatchStatus() {
        List<DetectedItem> items = List.of(new DetectedItem(null, 0, "소파", "소파",
                new BoundingBox(400, 100, 900, 600), 650, 350, List.of(0.5)));
        ImageDetection running = running(1);
        ImageDetection done = running(1);
        done.completeWith(1);
        ImageDetection empty = running(1);
        empty.completeWith(0);

        assertThatThrownBy(() -> running.requireSavableWith(items)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> done.requireSavableWith(List.of())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> empty.requireSavableWith(items)).isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> done.requireSavableWith(items)).doesNotThrowAnyException();
        assertThatCode(() -> empty.requireSavableWith(List.of())).doesNotThrowAnyException();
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

    @Test
    @DisplayName("마지막 시도까지 2분 넘게 멈췄으면 버려진 작업으로 본다")
    void isAbandonedWhenLastAttemptIsStale() {
        ImageDetection detection = running(ImageDetection.MAX_ATTEMPTS);

        assertThat(detection.isAbandoned(CLAIMED_AT.plusMinutes(2).plusSeconds(1))).isTrue();
    }

    @Test
    @DisplayName("시도 횟수가 남았거나 아직 2분이 안 됐으면 버려진 작업이 아니다")
    void isNotAbandonedWhenRetryIsPossibleOrStillFresh() {
        assertThat(running(1).isAbandoned(CLAIMED_AT.plusMinutes(10))).isFalse();
        assertThat(running(ImageDetection.MAX_ATTEMPTS).isAbandoned(CLAIMED_AT.plusMinutes(2))).isFalse();
    }

    @Test
    @DisplayName("끝난 작업은 버려진 작업이 아니다")
    void isNotAbandonedWhenFinished() {
        ImageDetection detection = running(ImageDetection.MAX_ATTEMPTS);
        detection.fail("GEMINI_TIMEOUT");

        assertThat(detection.isAbandoned(CLAIMED_AT.plusMinutes(10))).isFalse();
    }

    private ImageDetection running(int attemptCount) {
        return ImageDetection.reconstitute(1L, 100L, DetectionStatus.RUNNING, "gemini-3.5-flash-lite",
                attemptCount, CLAIMED_AT, null);
    }
}
