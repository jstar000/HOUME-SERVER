package or.sopt.houme.detection.domain;

import java.util.List;
import java.util.Optional;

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
 * @param cropEmbedding 조각 사진의 임베딩. 비어 있을 수 없다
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
    public static final int LABEL_MAX_LENGTH = 255;
    public static final int FURNITURE_TYPE_MAX_LENGTH = 50;

    public DetectedItem {
        if (!isValid(itemIndex, label, furnitureType, box, dotY, dotX, cropEmbedding)) {
            throw new IllegalStateException(
                    "유효하지 않은 감지 가구입니다. itemIndex=%d, label=%s, furnitureType=%s, box=%s, dot=(%d, %d)"
                            .formatted(itemIndex, label, furnitureType, box, dotY, dotX));
        }
        cropEmbedding = List.copyOf(cropEmbedding);
    }

    /**
     * 외부(모델 응답, 임베딩 API)에서 받은 값으로 감지 가구를 만든다.
     * 이름은 앞뒤 공백을 떼고 컬럼 길이에 맞춰 자르며, 비었거나 컬럼보다 긴 유형은 null 로 본다.
     * PostgreSQL 이 저장하지 못하는 NUL 문자는 뺀다.
     * 그래도 저장할 수 없는 값(이름 없음, 상자 없음, 범위 밖 점, 빈 임베딩 등)이면 빈 값을 돌려준다.
     */
    public static Optional<DetectedItem> of(int itemIndex, String label, String furnitureType, BoundingBox box,
                                            int dotY, int dotX, List<Double> cropEmbedding) {
        String normalizedLabel = label == null ? null : truncate(removeNul(label).strip(), LABEL_MAX_LENGTH);
        String normalizedType = normalizeType(furnitureType);
        return isValid(itemIndex, normalizedLabel, normalizedType, box, dotY, dotX, cropEmbedding)
                ? Optional.of(new DetectedItem(null, itemIndex, normalizedLabel, normalizedType, box, dotY, dotX, cropEmbedding))
                : Optional.empty();
    }

    private static boolean isValid(int itemIndex, String label, String furnitureType, BoundingBox box,
                                   int dotY, int dotX, List<Double> cropEmbedding) {
        return itemIndex >= 0
                && label != null && !label.isBlank() && label.length() <= LABEL_MAX_LENGTH
                && (furnitureType == null || (!furnitureType.isBlank() && furnitureType.length() <= FURNITURE_TYPE_MAX_LENGTH))
                && box != null
                && inRange(dotY) && inRange(dotX)
                && cropEmbedding != null && !cropEmbedding.isEmpty()
                && cropEmbedding.stream().allMatch(value -> value != null && Double.isFinite(value));
    }

    private static boolean inRange(int value) {
        return value >= BoundingBox.MIN && value <= BoundingBox.MAX;
    }

    private static String normalizeType(String furnitureType) {
        if (furnitureType == null) {
            return null;
        }
        String stripped = removeNul(furnitureType).strip();
        return stripped.isEmpty() || stripped.length() > FURNITURE_TYPE_MAX_LENGTH ? null : stripped;
    }

    static String removeNul(String value) {
        return value.replace("\0", "");
    }

    private static String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
