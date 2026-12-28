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
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE ImageDetectionJpaEntity d
               SET d.claimedAt = :now,
                   d.attemptCount = d.attemptCount + 1
             WHERE d.generateImageId = :generateImageId
               AND d.status = :running
               AND d.claimedAt < :staleBefore
               AND d.attemptCount < :maxAttempts
            """)
    int reclaimStale(@Param("generateImageId") Long generateImageId,
                     @Param("running") DetectionStatus running,
                     @Param("staleBefore") LocalDateTime staleBefore,
                     @Param("maxAttempts") int maxAttempts,
                     @Param("now") LocalDateTime now);
}
