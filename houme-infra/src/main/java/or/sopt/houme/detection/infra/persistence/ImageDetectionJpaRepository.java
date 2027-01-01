package or.sopt.houme.detection.infra.persistence;

import or.sopt.houme.detection.domain.DetectionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

public interface ImageDetectionJpaRepository extends JpaRepository<ImageDetectionJpaEntity, Long> {

    Optional<ImageDetectionJpaEntity> findByGenerateImageId(Long generateImageId);

    /**
     * 멈춘 작업을 다시 차지한다. 조건 확인과 갱신이 UPDATE 한 문장이라, 동시에 여러 요청이 와도 한 요청만 1을 돌려받는다.
     * 벌크 UPDATE 는 감사 필드를 갱신하지 않으므로 updatedAt 도 직접 넣는다.
     * OSIV 로 요청 전체가 영속성 컨텍스트를 함께 쓸 수 있어 {@code clearAutomatically} 는 켜지 않는다.
     */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE ImageDetectionJpaEntity d
               SET d.model = :model,
                   d.claimedAt = :now,
                   d.attemptCount = d.attemptCount + 1,
                   d.updatedAt = :now
             WHERE d.generateImageId = :generateImageId
               AND d.status = :running
               AND d.claimedAt < :staleBefore
               AND d.attemptCount < :maxAttempts
            """)
    int reclaimStale(@Param("generateImageId") Long generateImageId,
                     @Param("model") String model,
                     @Param("running") DetectionStatus running,
                     @Param("staleBefore") LocalDateTime staleBefore,
                     @Param("maxAttempts") int maxAttempts,
                     @Param("now") LocalDateTime now);

    /**
     * 작업을 끝낸다. 아직 RUNNING 이고 시도 횟수가 같을 때만(= 그사이 아무도 이어받지 않았을 때만) 갱신된다.
     * 호출자의 트랜잭션 안에서 실행하며, 호출자 영속성 컨텍스트를 비우지 않도록 {@code clearAutomatically} 는 켜지 않는다.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE ImageDetectionJpaEntity d
               SET d.status = :status,
                   d.failureReason = :failureReason,
                   d.updatedAt = :now
             WHERE d.id = :id
               AND d.status = :running
               AND d.attemptCount = :attemptCount
            """)
    int finishIfOwner(@Param("id") Long id,
                      @Param("attemptCount") int attemptCount,
                      @Param("running") DetectionStatus running,
                      @Param("status") DetectionStatus status,
                      @Param("failureReason") String failureReason,
                      @Param("now") LocalDateTime now);
}
