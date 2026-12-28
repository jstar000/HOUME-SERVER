package or.sopt.houme.detection.infra.persistence;

import or.sopt.houme.detection.domain.BoundingBox;
import or.sopt.houme.detection.domain.DetectedItem;
import or.sopt.houme.detection.domain.DetectionStatus;
import or.sopt.houme.detection.domain.ImageDetection;
import or.sopt.houme.detection.domain.port.out.ImageDetectionPort;
import or.sopt.houme.global.config.QuerydslConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 점유는 실제로 커밋된 행의 유니크 제약으로 판정되므로, 테스트 메서드를 트랜잭션으로 감싸지 않고
 * (NOT_SUPPORTED) 끝난 뒤 직접 지운다.
 */
@DataJpaTest
@Import({ImageDetectionPersistenceAdapter.class, QuerydslConfig.class})
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ImageDetectionPersistenceAdapterTest {

    private static final Long GENERATE_IMAGE_ID = 910_001L;
    private static final String MODEL = "gemini-3.5-flash-lite";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 29, 9, 0);

    @Autowired
    private ImageDetectionPort imageDetectionPort;

    @Autowired
    private ImageDetectionJpaRepository detectionRepository;

    @Autowired
    private DetectedItemJpaRepository itemRepository;

    @AfterEach
    void cleanUp() {
        itemRepository.deleteAllInBatch();
        detectionRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("처음 점유하면 RUNNING 상태, 시도 1회로 만들어진다")
    void claimsNewDetection() {
        Optional<ImageDetection> claimed = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);

        assertThat(claimed).isPresent();
        assertThat(claimed.get().getId()).isNotNull();
        assertThat(claimed.get().getGenerateImageId()).isEqualTo(GENERATE_IMAGE_ID);
        assertThat(claimed.get().getStatus()).isEqualTo(DetectionStatus.RUNNING);
        assertThat(claimed.get().getModel()).isEqualTo(MODEL);
        assertThat(claimed.get().getAttemptCount()).isEqualTo(1);
        assertThat(claimed.get().getClaimedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("이미 점유된 이미지는 다시 점유할 수 없다")
    void cannotClaimTwice() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);

        Optional<ImageDetection> second = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW.plusSeconds(1));

        assertThat(second).isEmpty();
        assertThat(detectionRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 이미지를 동시에 점유하려 하면 정확히 한 요청만 성공한다")
    void onlyOneConcurrentClaimSucceeds() throws Exception {
        int requests = 8;
        ExecutorService pool = Executors.newFixedThreadPool(requests);
        CountDownLatch ready = new CountDownLatch(requests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Optional<ImageDetection>>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < requests; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int succeeded = 0;
            for (Future<Optional<ImageDetection>> future : futures) {
                if (future.get(30, TimeUnit.SECONDS).isPresent()) {
                    succeeded++;
                }
            }

            assertThat(succeeded).isEqualTo(1);
            assertThat(detectionRepository.count()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("다른 이미지는 각각 점유할 수 있다")
    void claimsDifferentImagesIndependently() {
        assertThat(imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW)).isPresent();
        assertThat(imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID + 1, MODEL, NOW)).isPresent();
    }

    @Test
    @DisplayName("2분 넘게 RUNNING 인 작업은 다시 점유되고 시도 횟수가 늘어난다")
    void reclaimsStaleDetection() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);
        LocalDateTime later = NOW.plusMinutes(3);

        boolean reclaimed = imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, later);

        assertThat(reclaimed).isTrue();
        ImageDetection found = imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow();
        assertThat(found.getStatus()).isEqualTo(DetectionStatus.RUNNING);
        assertThat(found.getAttemptCount()).isEqualTo(2);
        assertThat(found.getClaimedAt()).isEqualTo(later);
    }

    @Test
    @DisplayName("2분이 지나지 않은 작업은 다시 점유할 수 없다")
    void doesNotReclaimFreshDetection() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);

        boolean reclaimed = imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, NOW.plusMinutes(2));

        assertThat(reclaimed).isFalse();
        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow().getAttemptCount())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("최대 시도 횟수에 도달한 작업은 다시 점유할 수 없다")
    void doesNotReclaimAfterMaxAttempts() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);
        assertThat(imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, NOW.plusMinutes(3))).isTrue();

        boolean reclaimedAgain = imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, NOW.plusMinutes(10));

        assertThat(reclaimedAgain).isFalse();
        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow().getAttemptCount())
                .isEqualTo(ImageDetection.MAX_ATTEMPTS);
    }

    @Test
    @DisplayName("끝난 작업은 오래됐어도 다시 점유할 수 없다")
    void doesNotReclaimFinishedDetection() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        detection.completeWith(0);
        imageDetectionPort.save(detection);

        boolean reclaimed = imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, NOW.plusMinutes(10));

        assertThat(reclaimed).isFalse();
    }

    @Test
    @DisplayName("없는 이미지의 작업은 조회되지 않고 다시 점유도 되지 않는다")
    void unknownImageHasNoDetection() {
        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID)).isEmpty();
        assertThat(imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, NOW)).isFalse();
    }

    @Test
    @DisplayName("실패로 끝낸 상태와 사유가 저장된다")
    void savesFailedStatusWithReason() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        detection.fail("GEMINI_TIMEOUT");

        imageDetectionPort.save(detection);

        ImageDetection found = imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow();
        assertThat(found.getStatus()).isEqualTo(DetectionStatus.FAILED);
        assertThat(found.getFailureReason()).isEqualTo("GEMINI_TIMEOUT");
    }

    @Test
    @DisplayName("감지된 가구를 저장하면 순번 순서로 조회되고 값이 그대로 돌아온다")
    void savesAndFindsItemsInOrder() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        DetectedItem lamp = new DetectedItem(null, 1, "분홍 유리 단스탠드", "조명",
                new BoundingBox(100, 600, 300, 700), 200, 650, List.of(0.5, -0.25));
        DetectedItem sofa = new DetectedItem(null, 0, "베이지 패브릭 2인 소파", "소파",
                new BoundingBox(400, 100, 900, 600), 650, 350, List.of(0.125, 0.75, -0.5));

        imageDetectionPort.saveItems(detection.getId(), List.of(lamp, sofa));

        List<DetectedItem> found = imageDetectionPort.findItemsByDetectionId(detection.getId());
        assertThat(found).extracting(DetectedItem::itemIndex).containsExactly(0, 1);
        DetectedItem first = found.get(0);
        assertThat(first.id()).isNotNull();
        assertThat(first.label()).isEqualTo("베이지 패브릭 2인 소파");
        assertThat(first.furnitureType()).isEqualTo("소파");
        assertThat(first.box()).isEqualTo(new BoundingBox(400, 100, 900, 600));
        assertThat(first.dotY()).isEqualTo(650);
        assertThat(first.dotX()).isEqualTo(350);
        assertThat(first.cropEmbedding()).containsExactly(0.125, 0.75, -0.5);
    }

    @Test
    @DisplayName("가구 유형이 없는 가구도 저장된다")
    void savesItemWithoutFurnitureType() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        DetectedItem item = new DetectedItem(null, 0, "라탄 러그", null,
                new BoundingBox(700, 0, 1000, 1000), 850, 500, List.of(0.5));

        imageDetectionPort.saveItems(detection.getId(), List.of(item));

        assertThat(imageDetectionPort.findItemsByDetectionId(detection.getId()))
                .singleElement()
                .extracting(DetectedItem::furnitureType)
                .isNull();
    }

    @Test
    @DisplayName("한 작업 안에서 같은 순번의 가구는 중복 저장되지 않는다")
    void rejectsDuplicateItemIndex() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        DetectedItem item = new DetectedItem(null, 0, "소파", "소파",
                new BoundingBox(400, 100, 900, 600), 650, 350, List.of(0.5));
        imageDetectionPort.saveItems(detection.getId(), List.of(item));

        assertThatThrownBy(() -> imageDetectionPort.saveItems(detection.getId(), List.of(item)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
