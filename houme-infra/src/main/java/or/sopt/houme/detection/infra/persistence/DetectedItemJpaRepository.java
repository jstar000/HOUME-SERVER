package or.sopt.houme.detection.infra.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DetectedItemJpaRepository extends JpaRepository<DetectedItemJpaEntity, Long> {

    List<DetectedItemJpaEntity> findAllByDetectionIdOrderByItemIndexAsc(Long detectionId);
}
