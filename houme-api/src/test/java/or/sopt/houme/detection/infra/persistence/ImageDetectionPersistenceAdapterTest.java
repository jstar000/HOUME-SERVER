package or.sopt.houme.detection.infra.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Table;
import or.sopt.houme.detection.domain.BoundingBox;
import or.sopt.houme.detection.domain.DetectedItem;
import or.sopt.houme.detection.domain.DetectionStatus;
import or.sopt.houme.detection.domain.ImageDetection;
import or.sopt.houme.detection.domain.port.out.ImageDetectionPort;
import or.sopt.houme.global.config.QuerydslConfig;
import or.sopt.houme.tag.infra.persistence.TagJpaEntity;
import or.sopt.houme.tag.infra.persistence.TagJpaRepository;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 점유와 재점유는 실제로 커밋된 행을 두고 다투는 동작이라 두 가지를 기본 설정과 다르게 했다.
 * <ul>
 *   <li>{@code @DataJpaTest} 는 기본으로 내장 H2 를 쓰므로, Testcontainers PostgreSQL 에서 돌도록 교체를 끈다.</li>
 *   <li>테스트 메서드를 트랜잭션으로 감싸지 않고(NOT_SUPPORTED), 끝난 뒤 직접 지운다.</li>
 * </ul>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ImageDetectionPersistenceAdapter.class, QuerydslConfig.class})
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("가구 감지 작업 저장소 (PostgreSQL)")
class ImageDetectionPersistenceAdapterTest {

    private static final Long GENERATE_IMAGE_ID = 910_001L;
    private static final String MODEL = "gemini-3.5-flash-lite";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 29, 9, 0);
    private static final int CONCURRENT_REQUESTS = 8;

    @Autowired
    private ImageDetectionPort imageDetectionPort;

    @Autowired
    private ImageDetectionJpaRepository detectionRepository;

    @Autowired
    private DetectedItemJpaRepository itemRepository;

    @Autowired
    private TagJpaRepository tagRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @AfterEach
    void cleanUp() {
        itemRepository.deleteAllInBatch();
        detectionRepository.deleteAllInBatch();
    }

    // ===== 점유 =====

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
        int succeeded = countSuccesses(() -> imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW));

        assertThat(succeeded).isEqualTo(1);
        assertThat(detectionRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 이미지는 각각 점유할 수 있다")
    void claimsDifferentImagesIndependently() {
        assertThat(imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW)).isPresent();
        assertThat(imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID + 1, MODEL, NOW)).isPresent();
    }

    @Test
    @DisplayName("중복이 아닌 다른 이유로 저장에 실패하면 '이미 점유됨'으로 숨기지 않고 예외를 낸다")
    void doesNotHideOtherConstraintViolations() {
        String tooLongModel = "m".repeat(101);

        assertThatThrownBy(() -> imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, tooLongModel, NOW))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(detectionRepository.count()).isZero();
    }

    @Test
    @DisplayName("같은 이미지의 행이 이미 있을 때 101자 모델 이름으로 점유하면 빈 값이 아니라 예외를 낸다")
    void doesNotHideOtherConstraintViolationsWhenRowAlreadyExists() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);
        String tooLongModel = "m".repeat(101);

        assertThatThrownBy(() -> imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, tooLongModel, NOW.plusSeconds(1)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(detectionRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("어댑터가 확인하는 유니크 제약 이름은 엔티티 선언과 일치한다")
    void uniqueConstraintNameMatchesEntityAnnotation() {
        Table table = ImageDetectionJpaEntity.class.getAnnotation(Table.class);

        assertThat(table).isNotNull();
        assertThat(table.uniqueConstraints())
                .anySatisfy(constraint -> {
                    assertThat(constraint.name())
                            .isEqualTo(ImageDetectionPersistenceAdapter.UNIQUE_GENERATE_IMAGE_CONSTRAINT);
                    assertThat(constraint.columnNames()).containsExactly("generate_image_id");
                });
    }

    @Test
    @DisplayName("바깥 트랜잭션 안에서 중복 점유를 시도해도 바깥 트랜잭션은 정상 커밋된다")
    void duplicateClaimDoesNotPoisonOuterTransaction() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        Optional<ImageDetection> second = outer.execute(status ->
                imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW.plusSeconds(1)));

        assertThat(second).isEmpty();
        assertThat(detectionRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("점유한 뒤 바깥 트랜잭션이 롤백돼도 점유 기록은 남는다")
    void claimSurvivesOuterRollback() {
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        outer.executeWithoutResult(status -> {
            imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);
            status.setRollbackOnly();
        });

        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID)).isPresent();
    }

    // ===== 재점유 =====

    @Test
    @DisplayName("2분 넘게 RUNNING 인 작업은 다시 점유되고 시도 횟수가 늘어난다")
    void reclaimsStaleDetection() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);
        LocalDateTime later = NOW.plusMinutes(3);

        Optional<ImageDetection> reclaimed = imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, MODEL, later);

        assertThat(reclaimed).isPresent();
        assertThat(reclaimed.get().getStatus()).isEqualTo(DetectionStatus.RUNNING);
        assertThat(reclaimed.get().getAttemptCount()).isEqualTo(2);
        assertThat(reclaimed.get().getClaimedAt()).isEqualTo(later);
    }

    @Test
    @DisplayName("다른 모델로 이어받으면 작업에 이번 시도의 모델이 기록된다")
    void reclaimRecordsModelOfCurrentAttempt() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);

        ImageDetection reclaimed = imageDetectionPort
                .reclaimStale(GENERATE_IMAGE_ID, "other-model", NOW.plusMinutes(3)).orElseThrow();

        assertThat(reclaimed.getModel()).isEqualTo("other-model");
    }

    @Test
    @DisplayName("멈춘 작업을 동시에 이어받으려 하면 정확히 한 요청만 성공한다")
    void onlyOneConcurrentReclaimSucceeds() throws Exception {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);

        int succeeded = countSuccesses(() -> imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, MODEL, NOW.plusMinutes(3)));

        assertThat(succeeded).isEqualTo(1);
        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow().getAttemptCount())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("2분이 지나지 않은 작업은 다시 점유할 수 없다")
    void doesNotReclaimFreshDetection() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);

        Optional<ImageDetection> reclaimed = imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, MODEL, NOW.plusMinutes(2));

        assertThat(reclaimed).isEmpty();
        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow().getAttemptCount())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("최대 시도 횟수에 도달한 작업은 다시 점유할 수 없다")
    void doesNotReclaimAfterMaxAttempts() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);
        assertThat(imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, MODEL, NOW.plusMinutes(3))).isPresent();

        Optional<ImageDetection> reclaimedAgain = imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, MODEL, NOW.plusMinutes(10));

        assertThat(reclaimedAgain).isEmpty();
        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow().getAttemptCount())
                .isEqualTo(ImageDetection.MAX_ATTEMPTS);
    }

    @Test
    @DisplayName("끝난 작업은 오래됐어도 다시 점유할 수 없다")
    void doesNotReclaimFinishedDetection() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        detection.completeWith(0);
        imageDetectionPort.saveResultIfOwner(detection, List.of(), NOW.plusSeconds(5));

        assertThat(imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, MODEL, NOW.plusMinutes(10))).isEmpty();
    }

    @Test
    @DisplayName("없는 이미지의 작업은 조회되지 않고 다시 점유도 되지 않는다")
    void unknownImageHasNoDetection() {
        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID)).isEmpty();
        assertThat(imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, MODEL, NOW)).isEmpty();
    }

    @Test
    @DisplayName("요청 전체가 영속성 컨텍스트 하나를 쓸 때(OSIV) 다시 점유해도 다른 엔티티는 관리 상태로 남고 새 시도 횟수가 보인다")
    void reclaimKeepsOtherEntitiesManagedUnderOpenEntityManagerInView() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);
        Long tagId = tagRepository.saveAndFlush(
                TagJpaEntity.forInsert("detection_test_tag", 910_001, "감지테스트태그", "initial prompt")).getId();

        try (EntityManager requestEntityManager = entityManagerFactory.createEntityManager()) {
            TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(requestEntityManager));
            try {
                TagJpaEntity loadedTag = tagRepository.findById(tagId).orElseThrow();
                assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow().getAttemptCount())
                        .isEqualTo(1);

                Optional<ImageDetection> reclaimed = imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, MODEL, NOW.plusMinutes(3));

                assertThat(reclaimed).isPresent();
                assertThat(reclaimed.get().getAttemptCount()).isEqualTo(2);
                assertThat(requestEntityManager.contains(loadedTag)).isTrue();
            } finally {
                TransactionSynchronizationManager.unbindResource(entityManagerFactory);
            }
        } finally {
            tagRepository.deleteById(tagId);
        }
    }

    // ===== 결과 저장 =====

    @Test
    @DisplayName("감지를 끝내면 DONE 상태와 가구 목록이 함께 저장되고, 가구는 순번 순서로 조회된다")
    void savesDoneResultWithItemsInOrder() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        DetectedItem lamp = new DetectedItem(null, 1, "분홍 유리 단스탠드", "조명",
                new BoundingBox(100, 600, 300, 700), 200, 650, List.of(0.5, -0.25));
        DetectedItem sofa = new DetectedItem(null, 0, "베이지 패브릭 2인 소파", "소파",
                new BoundingBox(400, 100, 900, 600), 650, 350, List.of(0.125, 0.75, -0.5));
        detection.completeWith(2);

        boolean saved = imageDetectionPort.saveResultIfOwner(detection, List.of(lamp, sofa), NOW.plusSeconds(30));

        assertThat(saved).isTrue();
        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow().getStatus())
                .isEqualTo(DetectionStatus.DONE);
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
        DetectedItem rug = new DetectedItem(null, 0, "라탄 러그", null,
                new BoundingBox(700, 0, 1000, 1000), 850, 500, List.of(0.5));
        detection.completeWith(1);

        imageDetectionPort.saveResultIfOwner(detection, List.of(rug), NOW.plusSeconds(30));

        assertThat(imageDetectionPort.findItemsByDetectionId(detection.getId()))
                .singleElement()
                .extracting(DetectedItem::furnitureType)
                .isNull();
    }

    @Test
    @DisplayName("가구를 못 찾았으면 EMPTY 로 저장된다")
    void savesEmptyResult() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        detection.completeWith(0);

        boolean saved = imageDetectionPort.saveResultIfOwner(detection, List.of(), NOW.plusSeconds(30));

        assertThat(saved).isTrue();
        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow().getStatus())
                .isEqualTo(DetectionStatus.EMPTY);
        assertThat(imageDetectionPort.findItemsByDetectionId(detection.getId())).isEmpty();
    }

    @Test
    @DisplayName("실패로 끝낸 상태와 사유가 저장된다")
    void savesFailedResultWithReason() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        detection.fail("GEMINI_TIMEOUT");

        boolean saved = imageDetectionPort.saveResultIfOwner(detection, List.of(), NOW.plusSeconds(30));

        assertThat(saved).isTrue();
        ImageDetection found = imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow();
        assertThat(found.getStatus()).isEqualTo(DetectionStatus.FAILED);
        assertThat(found.getFailureReason()).isEqualTo("GEMINI_TIMEOUT");
    }

    @Test
    @DisplayName("다른 요청이 이어받은 뒤 늦게 끝난 이전 시도의 결과는 저장되지 않는다")
    void discardsLateResultAfterReclaim() {
        ImageDetection firstAttempt = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, MODEL, NOW.plusMinutes(3)).orElseThrow();
        DetectedItem sofa = new DetectedItem(null, 0, "소파", "소파",
                new BoundingBox(400, 100, 900, 600), 650, 350, List.of(0.5));
        firstAttempt.completeWith(1);

        boolean saved = imageDetectionPort.saveResultIfOwner(firstAttempt, List.of(sofa), NOW.plusMinutes(4));

        assertThat(saved).isFalse();
        ImageDetection found = imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow();
        assertThat(found.getStatus()).isEqualTo(DetectionStatus.RUNNING);
        assertThat(found.getAttemptCount()).isEqualTo(2);
        assertThat(imageDetectionPort.findItemsByDetectionId(firstAttempt.getId())).isEmpty();
    }

    @Test
    @DisplayName("이어받은 쪽의 결과는 정상 저장된다")
    void savesResultOfReclaimedAttempt() {
        imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW);
        ImageDetection secondAttempt = imageDetectionPort.reclaimStale(GENERATE_IMAGE_ID, MODEL, NOW.plusMinutes(3)).orElseThrow();
        secondAttempt.completeWith(0);

        boolean saved = imageDetectionPort.saveResultIfOwner(secondAttempt, List.of(), NOW.plusMinutes(4));

        assertThat(saved).isTrue();
        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow().getStatus())
                .isEqualTo(DetectionStatus.EMPTY);
    }

    @Test
    @DisplayName("같은 결과를 두 번 저장하려 하면 두 번째는 저장되지 않는다")
    void doesNotSaveResultTwice() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        detection.completeWith(0);
        imageDetectionPort.saveResultIfOwner(detection, List.of(), NOW.plusSeconds(30));

        assertThat(imageDetectionPort.saveResultIfOwner(detection, List.of(), NOW.plusSeconds(31))).isFalse();
    }

    @Test
    @DisplayName("가구 목록에 같은 순번이 섞여 있으면 가구도 상태도 저장되지 않는다")
    void rollsBackStatusWhenItemsViolateUniqueIndex() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        DetectedItem first = new DetectedItem(null, 0, "소파", "소파",
                new BoundingBox(400, 100, 900, 600), 650, 350, List.of(0.5));
        DetectedItem sameIndex = new DetectedItem(null, 0, "의자", "의자/스툴",
                new BoundingBox(100, 100, 300, 300), 200, 200, List.of(0.25));
        detection.completeWith(2);

        assertThatThrownBy(() -> imageDetectionPort.saveResultIfOwner(detection, List.of(first, sameIndex), NOW.plusSeconds(30)))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow().getStatus())
                .isEqualTo(DetectionStatus.RUNNING);
        assertThat(imageDetectionPort.findItemsByDetectionId(detection.getId())).isEmpty();
    }

    @Test
    @DisplayName("아직 끝나지 않은 작업의 결과는 저장할 수 없다")
    void rejectsUnfinishedDetection() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();

        assertThatThrownBy(() -> imageDetectionPort.saveResultIfOwner(detection, List.of(), NOW.plusSeconds(30)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("DONE 인데 가구가 하나도 없으면 저장하지 않고 예외를 낸다")
    void cannotSaveDoneWithoutItems() {
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        detection.completeWith(3);

        assertThatThrownBy(() -> imageDetectionPort.saveResultIfOwner(detection, List.of(), NOW.plusSeconds(30)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow().getStatus())
                .isEqualTo(DetectionStatus.RUNNING);
    }

    @Test
    @DisplayName("바깥 트랜잭션에서 다른 엔티티를 조회한 뒤 saveResultIfOwner 를 호출해도 그 엔티티의 수정이 커밋 후 DB 에 남는다")
    void preservesOtherManagedEntitiesInOuterTransaction() {
        TagJpaEntity savedTag = tagRepository.saveAndFlush(
                TagJpaEntity.forInsert("detection_test_tag", 910_001, "감지테스트태그", "initial prompt")
        );
        Long tagId = savedTag.getId();
        ImageDetection detection = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        detection.completeWith(0);
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        try {
            outer.executeWithoutResult(status -> {
                TagJpaEntity loadedTag = tagRepository.findById(tagId).orElseThrow();
                boolean saved = imageDetectionPort.saveResultIfOwner(detection, List.of(), NOW.plusSeconds(30));
                assertThat(saved).isTrue();
                assertThat(Hibernate.isInitialized(detectionRepository.getReferenceById(detection.getId()))).isFalse();

                loadedTag.apply("detection_test_tag_updated", 910_001, "감지테스트태그", "updated prompt");
            });

            TagJpaEntity reloaded = tagRepository.findById(tagId).orElseThrow();
            assertThat(reloaded.getTagName()).isEqualTo("detection_test_tag_updated");
            assertThat(reloaded.getTagPrompt()).isEqualTo("updated prompt");
        } finally {
            tagRepository.deleteById(tagId);
        }
    }

    @Test
    @DisplayName("바깥 트랜잭션에서 감지 작업을 먼저 조회한 뒤 DONE 저장하면 같은 트랜잭션에서 다시 조회해도 DONE 이 보인다")
    void seesUpdatedStatusWhenDetectionWasLoadedInOuterTransaction() {
        ImageDetection claimed = imageDetectionPort.tryClaimWithFlush(GENERATE_IMAGE_ID, MODEL, NOW).orElseThrow();
        DetectedItem sofa = new DetectedItem(null, 0, "베이지 패브릭 2인 소파", "소파",
                new BoundingBox(400, 100, 900, 600), 650, 350, List.of(0.5));
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        ImageDetection foundAfterSave = outer.execute(status -> {
            ImageDetection loadedBeforeSave = imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow();
            assertThat(loadedBeforeSave.getStatus()).isEqualTo(DetectionStatus.RUNNING);

            loadedBeforeSave.completeWith(1);
            boolean saved = imageDetectionPort.saveResultIfOwner(loadedBeforeSave, List.of(sofa), NOW.plusSeconds(30));
            assertThat(saved).isTrue();

            return imageDetectionPort.findByGenerateImageId(GENERATE_IMAGE_ID).orElseThrow();
        });

        assertThat(foundAfterSave).isNotNull();
        assertThat(foundAfterSave.getStatus()).isEqualTo(DetectionStatus.DONE);
        assertThat(imageDetectionPort.findItemsByDetectionId(claimed.getId())).hasSize(1);
    }

    /** 같은 동작을 여러 스레드에서 동시에 실행하고, 값을 돌려받은(성공한) 횟수를 센다. */
    private int countSuccesses(Callable<Optional<ImageDetection>> action) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENT_REQUESTS);
        CountDownLatch ready = new CountDownLatch(CONCURRENT_REQUESTS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Optional<ImageDetection>>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < CONCURRENT_REQUESTS; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return action.call();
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
            return succeeded;
        } finally {
            pool.shutdownNow();
        }
    }
}
