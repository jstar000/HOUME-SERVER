package or.sopt.houme.detection.domain;

import java.util.List;

/**
 * 생성 이미지에서 감지한 가구 하나.
 *
 * @param id            영속화 전에는 null
 * @param itemIndex     한 감지 작업 안에서의 순번 (0부터)
 * @param label         모델이 붙인 이름 (예: "베이지 패브릭 2인 소파")
 * @param furnitureType 가구 유형 (예: "소파"). 모델이 유형을 주지 않으면 null
 * @param box           가구를 감싼 상자 (조각 사진을 자르는 기준)
 * @param dotY          가구 표면 위의 한 점 y (0~1000). 화면 핀 위치용
 * @param dotX          가구 표면 위의 한 점 x (0~1000)
 * @param cropEmbedding 조각 사진의 임베딩
 */
public record DetectedItem(
        Long id,
        int itemIndex,
        String label,
        String furnitureType,
        BoundingBox box,
        int dotY,
        int dotX,
        List<Double> cropEmbedding
) {
    public DetectedItem {
        cropEmbedding = List.copyOf(cropEmbedding);
    }
}
